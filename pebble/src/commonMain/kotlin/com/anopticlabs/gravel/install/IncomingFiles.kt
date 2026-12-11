package com.anopticlabs.gravel.install

import co.touchlab.kermit.Logger
import com.eygraber.uri.Uri
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.Buffer
import kotlinx.io.RawSource
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.uuid.Uuid

private val logger = Logger.withTag("IncomingFiles")

/** Largest file Gravel copies when it is handed one to install. */
const val MAX_INCOMING_FILE_BYTES: Long = 32L * 1024 * 1024

/** How long a file Gravel is handed has, from its arrival until it is copied and ready to show. */
val INCOMING_FILE_DEADLINE: Duration = 60.seconds

/**
 * Where reads from other apps' providers run: at most four at a time, on threads not counted against the IO
 * dispatcher's own limit (kotlinx.coroutines 1.11.0, CoroutineDispatcher.limitedParallelism, its Dispatchers.IO
 * section), so provider calls blocked past their deadline hold at most four threads.
 */
val INTAKE_DISPATCHER: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(4)

const val FILE_TOO_LARGE_MESSAGE = "This file is too large to install."
const val COULD_NOT_OPEN_FILE_MESSAGE = "Couldn't open this file."

/** What remains of [deadline] for a file that arrived at [arrived]. */
fun deadlineLeft(arrived: TimeMark, deadline: Duration = INCOMING_FILE_DEADLINE): Duration = deadline - arrived.elapsedNow()

/**
 * [open]'s result, run on [dispatcher] apart from the caller, so a canceled caller does not wait for it; a result that
 * comes back after the caller was canceled is closed, since nothing else would close it.
 */
@OptIn(DelicateCoroutinesApi::class)
suspend fun <T : AutoCloseable> openUnlessCanceled(dispatcher: CoroutineDispatcher, open: () -> T?): T? {
    // null until decided: true when the caller takes the result, false once the caller has been canceled.
    val taken = MutableStateFlow<Boolean?>(null)
    val opening = GlobalScope.async(dispatcher) {
        open().also { opened -> if (opened != null && !taken.compareAndSet(null, true)) opened.close() }
    }
    try {
        return opening.await()
    } catch (e: CancellationException) {
        if (taken.compareAndSet(null, false)) opening.cancel() else withContext(NonCancellable) { opening.await() }?.close()
        throw e
    }
}

sealed interface Deadlined<out T> {
    data class Done<T>(val value: T) : Deadlined<T>
    data object TimedOut : Deadlined<Nothing>
}

/**
 * [block]'s result, or [Deadlined.TimedOut] after [timeout]. [block] runs in [scope]; once the time is up it is
 * canceled and no longer waited for, since a provider call blocked in it does not stop for cancellation (see
 * `ArtUriReader`). A non-null result it still returns goes to [onLate].
 */
suspend fun <T : Any> awaitWithin(
    scope: CoroutineScope,
    timeout: Duration,
    onLate: (T) -> Unit,
    block: suspend () -> T?,
): Deadlined<T?> {
    // null until decided: true when the caller takes the result, false once the caller has given up.
    val taken = MutableStateFlow<Boolean?>(null)
    // A failure comes back as a value for the caller to rethrow; it does not fail [scope].
    val work = scope.async {
        val result = try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        result.getOrNull()?.let { if (!taken.compareAndSet(null, true)) onLate(it) }
        result
    }
    withTimeoutOrNull(timeout) { Deadlined.Done(work.await().getOrThrow()) }?.let { return it }
    if (taken.compareAndSet(null, false)) {
        work.cancel()
        return Deadlined.TimedOut
    }
    return Deadlined.Done(work.await().getOrThrow())
}

/** The watch files Gravel installs, by the extension their name ends in. */
enum class WatchFileKind(val extension: String) {
    App("pbw"),
    LanguagePack("pbl"),
    Firmware("pbz");

    companion object {
        fun of(name: String): WatchFileKind? = entries.firstOrNull { name.endsWith(".${it.extension}") }
    }
}

/** Reads the files other apps open with Gravel; the platform decides which links it reads. */
interface IncomingFileReader {
    /** False for a link Gravel does not read. */
    fun accepts(uri: Uri): Boolean

    /** The file name the link's provider reports. */
    suspend fun displayName(uri: Uri): String?

    /** The file's bytes, or null when the link is not accepted or cannot be opened. */
    suspend fun open(uri: Uri): RawSource?
}

sealed interface IncomingCopy {
    data class Copied(val file: Path) : IncomingCopy
    data object TooLarge : IncomingCopy
    data object Unreadable : IncomingCopy
}

/**
 * Copies each file Gravel is handed into a path of its own in [directory], so a later file cannot change one that is
 * waiting for the user. The first copy of a process deletes what earlier processes left there.
 */
class IncomingFileStore(
    private val directory: Path,
    private val maxBytes: Long = MAX_INCOMING_FILE_BYTES,
    private val ioDispatcher: CoroutineDispatcher = INTAKE_DISPATCHER,
) {
    private val firstUse = Mutex()
    private var swept = false

    /**
     * Copies [source], closing it, into a new file ending in [extension]. A copy canceled before it is returned, for
     * example at its deadline, closes the source and deletes its file at once, without waiting for a read in progress;
     * one not yet started never starts.
     */
    @OptIn(DelicateCoroutinesApi::class)
    suspend fun copy(source: RawSource, extension: String): IncomingCopy {
        val file = Path(directory, "${Uuid.random()}.$extension")
        val copying = GlobalScope.async(ioDispatcher) { copyInto(file, source) }
        try {
            return copying.await()
        } catch (e: CancellationException) {
            copying.cancel()
            withContext(NonCancellable) {
                source.close()
                SystemFileSystem.delete(file, mustExist = false)
            }
            throw e
        }
    }

    private suspend fun copyInto(file: Path, source: RawSource): IncomingCopy {
        firstUse.withLock {
            if (!swept) {
                sweep()
                swept = true
            }
        }
        val copied = try {
            source.use { input ->
                SystemFileSystem.createDirectories(directory)
                SystemFileSystem.sink(file).use { output -> copyAtMost(input, output) }
            }
        } catch (e: CancellationException) {
            // The canceling caller may have deleted the file before this copy created it.
            runCatching { SystemFileSystem.delete(file, mustExist = false) }
            throw e
        } catch (e: Exception) {
            logger.w(e) { "Couldn't copy an incoming file" }
            null
        }
        return when (copied) {
            true -> IncomingCopy.Copied(file)
            false -> IncomingCopy.TooLarge.also { SystemFileSystem.delete(file, mustExist = false) }
            null -> IncomingCopy.Unreadable.also { SystemFileSystem.delete(file, mustExist = false) }
        }
    }

    /** False once more than [maxBytes] arrive; stops at the next chunk once canceled. */
    private suspend fun copyAtMost(input: RawSource, output: kotlinx.io.RawSink): Boolean {
        val buffer = Buffer()
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.readAtMostTo(buffer, CHUNK_BYTES)
            if (read == -1L) return true
            total += read
            if (total > maxBytes) return false
            output.write(buffer, read)
        }
    }

    private fun sweep() {
        try {
            SystemFileSystem.createDirectories(directory)
            SystemFileSystem.list(directory).forEach { SystemFileSystem.delete(it, mustExist = false) }
        } catch (e: Exception) {
            logger.w(e) { "Couldn't clear old incoming files" }
        }
    }

    private companion object {
        const val CHUNK_BYTES = 64L * 1024
    }
}

/** A link another app opened with Gravel, resolved to the kind of watch file it names. */
class IncomingFiles(
    private val reader: IncomingFileReader,
    private val store: IncomingFileStore,
) {
    fun accepts(uri: Uri): Boolean = reader.accepts(uri)

    /** The file's name and kind, from the link's last segment or else the name its provider reports. */
    suspend fun identify(uri: Uri): Pair<String, WatchFileKind>? {
        val name = uri.lastPathSegment?.takeIf { WatchFileKind.of(it) != null } ?: reader.displayName(uri) ?: return null
        val kind = WatchFileKind.of(name) ?: return null
        return name to kind
    }

    suspend fun copy(uri: Uri, kind: WatchFileKind): IncomingCopy {
        val source = reader.open(uri) ?: return IncomingCopy.Unreadable
        return store.copy(source, kind.extension)
    }
}
