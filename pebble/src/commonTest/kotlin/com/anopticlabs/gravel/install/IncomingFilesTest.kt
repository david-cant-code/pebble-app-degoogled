package com.anopticlabs.gravel.install

import com.eygraber.uri.Uri
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.RawSource
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.readByteArray
import kotlin.concurrent.Volatile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.uuid.Uuid

class IncomingFilesTest {
    private val directory = Path(SystemTemporaryDirectory, "incoming-files-test-${Uuid.random()}")

    @AfterTest
    fun removeDirectory() {
        if (SystemFileSystem.exists(directory)) {
            SystemFileSystem.list(directory).forEach { SystemFileSystem.delete(it) }
            SystemFileSystem.delete(directory)
        }
    }

    private fun files(): List<Path> = SystemFileSystem.list(directory).toList()

    private fun Path.bytes(): ByteArray = SystemFileSystem.source(this).buffered().use { it.readByteArray() }

    private fun source(bytes: ByteArray): RawSource = Buffer().apply { write(bytes) }

    // [size] zero bytes, or a read failure if [fails]; records whether it was closed.
    private class RecordingSource(size: Long, private val fails: Boolean = false) : RawSource {
        @Volatile var closed = false
        private var left = size
        override fun readAtMostTo(sink: Buffer, byteCount: Long): Long {
            if (fails) throw IOException("damaged")
            if (left == 0L) return -1
            val read = minOf(left, byteCount)
            sink.write(ByteArray(read.toInt()))
            left -= read
            return read
        }
        override fun close() {
            closed = true
        }
    }

    @Test
    fun theLimitsAre32MiBAndSixtySeconds() {
        assertEquals(32L shl 20, MAX_INCOMING_FILE_BYTES)
        assertEquals(60.seconds, INCOMING_FILE_DEADLINE)
    }

    @Test
    fun theDefaultStoreCopiesAFileAtTheLimitAndRefusesOneOver() = runTest {
        val store = IncomingFileStore(directory)
        assertIs<IncomingCopy.Copied>(store.copy(RecordingSource(MAX_INCOMING_FILE_BYTES), "pbw"))
        assertEquals(IncomingCopy.TooLarge, store.copy(RecordingSource(MAX_INCOMING_FILE_BYTES + 1), "pbw"))
    }

    @Test
    fun aCopyClosesItsSourceWhateverItsResult() = runTest {
        val store = IncomingFileStore(directory, maxBytes = 10)
        val copied = RecordingSource(3)
        assertIs<IncomingCopy.Copied>(store.copy(copied, "pbw"))
        assertTrue(copied.closed, "Copied")
        val tooLarge = RecordingSource(11)
        assertEquals(IncomingCopy.TooLarge, store.copy(tooLarge, "pbw"))
        assertTrue(tooLarge.closed, "TooLarge")
        val failing = RecordingSource(3, fails = true)
        assertEquals(IncomingCopy.Unreadable, store.copy(failing, "pbw"))
        assertTrue(failing.closed, "Unreadable")
    }

    @Test
    fun aStoreThatCannotMakeItsDirectoryClosesTheSource() = runTest {
        SystemFileSystem.sink(directory).close()
        try {
            val source = RecordingSource(3)
            assertEquals(IncomingCopy.Unreadable, IncomingFileStore(directory).copy(source, "pbw"))
            assertTrue(source.closed)
        } finally {
            SystemFileSystem.delete(directory)
        }
    }

    @Test
    fun eachFileGetsACopyOfItsOwn() = runTest {
        val store = IncomingFileStore(directory)
        val first = assertIs<IncomingCopy.Copied>(store.copy(source(byteArrayOf(1, 2, 3)), "pbw")).file
        val second = assertIs<IncomingCopy.Copied>(store.copy(source(byteArrayOf(4, 5)), "pbw")).file
        assertNotEquals(first, second)
        assertContentEquals(byteArrayOf(1, 2, 3), first.bytes())
        assertContentEquals(byteArrayOf(4, 5), second.bytes())
        assertTrue(first.name.endsWith(".pbw"))
    }

    @Test
    fun aFileOverTheLimitIsRefusedAndLeavesNoCopy() = runTest {
        val store = IncomingFileStore(directory, maxBytes = 10)
        assertEquals(IncomingCopy.TooLarge, store.copy(source(ByteArray(11)), "pbz"))
        assertEquals(emptyList(), files())
    }

    @Test
    fun aFileAtTheLimitIsCopied() = runTest {
        val store = IncomingFileStore(directory, maxBytes = 10)
        assertIs<IncomingCopy.Copied>(store.copy(source(ByteArray(10)), "pbz"))
    }

    @Test
    fun aSourceThatFailsLeavesNoCopy() = runTest {
        val failing = object : RawSource {
            var reads = 0
            override fun readAtMostTo(sink: Buffer, byteCount: Long): Long {
                if (reads++ > 0) throw IOException("gone")
                sink.write(ByteArray(4))
                return 4
            }
            override fun close() {}
        }
        assertEquals(IncomingCopy.Unreadable, IncomingFileStore(directory).copy(failing, "pbl"))
        assertEquals(emptyList(), files())
    }

    @Test
    fun theFirstCopyClearsFilesAnEarlierProcessLeft() = runTest {
        SystemFileSystem.createDirectories(directory)
        val leftover = Path(directory, "leftover.pbw")
        SystemFileSystem.sink(leftover).close()
        val store = IncomingFileStore(directory)
        val first = assertIs<IncomingCopy.Copied>(store.copy(source(byteArrayOf(1)), "pbw")).file
        val second = assertIs<IncomingCopy.Copied>(store.copy(source(byteArrayOf(2)), "pbw")).file
        assertEquals(setOf(first, second), files().toSet())
    }

    private class FakeReader(
        private val name: String? = null,
        private val bytes: ByteArray? = byteArrayOf(9),
    ) : IncomingFileReader {
        var namesAsked = 0
        override fun accepts(uri: Uri) = true
        override suspend fun displayName(uri: Uri): String? = name.also { namesAsked++ }
        override suspend fun open(uri: Uri): RawSource? = bytes?.let { Buffer().apply { write(it) } }
    }

    @Test
    fun aLinkEndingInAWatchFileNameIsIdentifiedWithoutAskingItsProvider() = runTest {
        val reader = FakeReader(name = "ignored.txt")
        val intake = IncomingFiles(reader, IncomingFileStore(directory))
        assertEquals("app.pbw" to WatchFileKind.App, intake.identify(Uri.parse("content://files/app.pbw")))
        assertEquals(0, reader.namesAsked)
    }

    @Test
    fun otherLinksAreIdentifiedByTheNameTheirProviderReports() = runTest {
        val store = IncomingFileStore(directory)
        val link = Uri.parse("content://downloads/123")
        assertEquals("fr.pbl" to WatchFileKind.LanguagePack, IncomingFiles(FakeReader(name = "fr.pbl"), store).identify(link))
        assertEquals("fw.pbz" to WatchFileKind.Firmware, IncomingFiles(FakeReader(name = "fw.pbz"), store).identify(link))
        assertNull(IncomingFiles(FakeReader(name = "notes.txt"), store).identify(link))
        assertNull(IncomingFiles(FakeReader(name = null), store).identify(link))
    }

    @Test
    fun aLinkTheReaderCannotOpenIsUnreadable() = runTest {
        val intake = IncomingFiles(FakeReader(bytes = null), IncomingFileStore(directory))
        assertEquals(IncomingCopy.Unreadable, intake.copy(Uri.parse("content://files/app.pbw"), WatchFileKind.App))
    }

    @Test
    fun aLinkIsCopiedWithItsKindsExtension() = runTest {
        val intake = IncomingFiles(FakeReader(), IncomingFileStore(directory))
        val copy = assertIs<IncomingCopy.Copied>(intake.copy(Uri.parse("content://files/fr.pbl"), WatchFileKind.LanguagePack))
        assertTrue(copy.file.name.endsWith(".pbl"))
        assertContentEquals(byteArrayOf(9), copy.file.bytes())
    }

    @Test
    fun aCopyRecreatesItsDirectoryIfItWasRemoved() = runTest {
        val store = IncomingFileStore(directory)
        assertIs<IncomingCopy.Copied>(store.copy(source(byteArrayOf(1)), "pbw"))
        SystemFileSystem.list(directory).forEach { SystemFileSystem.delete(it) }
        SystemFileSystem.delete(directory)
        assertIs<IncomingCopy.Copied>(store.copy(source(byteArrayOf(2)), "pbw"))
    }

    @Test
    fun theDeadlineLeftCountsFromArrival() {
        val clock = TestTimeSource()
        val arrived = clock.markNow()
        clock += 20.seconds
        assertEquals(INCOMING_FILE_DEADLINE - 20.seconds, deadlineLeft(arrived))
    }
}
