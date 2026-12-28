package com.anopticlabs.gravel.locker

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import io.rebble.libpebblecommon.ErrorTracker
import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.connection.UserFacingError
import io.rebble.libpebblecommon.database.dao.FakeLockerAppPermissionDao
import io.rebble.libpebblecommon.database.entity.LockerEntry
import io.rebble.libpebblecommon.database.entity.LockerEntryAppstoreData
import io.rebble.libpebblecommon.locker.StaticLockerPBWCache
import io.rebble.libpebblecommon.locker.storeWithPermissions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.Buffer
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** A store app's file download through the real PBW cache: the download gate, the size cap and what is stored meanwhile. */
class StoreDownloadTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val id = Uuid.random()
    private val requests = AtomicInteger()
    @Volatile private var installed: LockerEntry? = entry(LINK)
    private var allowed: (asks: Int) -> Boolean = { true }
    private val asked = mutableListOf<String>()
    private var body: () -> ByteReadChannel = { ByteReadChannel(ByteArray(0)) }
    private val errors = ErrorTracker()
    private val reported = mutableListOf<UserFacingError>()
    private val cache = StaticLockerPBWCache(
        AppContext(),
        HttpClient(MockEngine { requests.incrementAndGet(); respond(body()) }),
        errors,
        PbwDownloadGate { url, _, _ -> allowed(synchronized(asked) { asked += url; asked.size }) },
    )

    @AfterTest
    fun cleanUp() {
        cache.deleteApp(id)
        scope.cancel()
    }

    private fun download() = runBlocking {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { errors.userFacingErrors.collect { synchronized(reported) { reported += it } } }
        cache.download(id, "1.0") { installed }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out waiting for $what" }
            Thread.sleep(20)
        }
    }

    @Test
    fun aFileAtTheCapIsStored() {
        body = { ByteReadChannel(ByteArray(MAX_PBW_DOWNLOAD_BYTES.toInt())) }
        val stored = download()
        assertEquals(MAX_PBW_DOWNLOAD_BYTES, stored?.let { SystemFileSystem.metadataOrNull(it)?.size })
    }

    @Test
    fun theCapIs32MiB() {
        assertEquals(32L * 1024 * 1024, MAX_PBW_DOWNLOAD_BYTES)
    }

    @Test
    fun aFileOneByteOverTheCapIsRefused() {
        body = { ByteReadChannel(ByteArray(MAX_PBW_DOWNLOAD_BYTES.toInt() + 1)) }
        assertNull(download())
        waitFor("the error report") { synchronized(reported) { reported.isNotEmpty() } }
        val tooLarge = synchronized(reported) { reported.any { it is UserFacingError.FailedToDownloadPbw && "too large" in it.message } }
        assertTrue(tooLarge, "$reported")
    }

    @Test
    fun aLargerFileIsRefusedBeforeItIsAllRead() {
        val written = AtomicLong()
        val chunk = ByteArray(64 * 1024)
        body = {
            scope.writer {
                repeat((3 * MAX_PBW_DOWNLOAD_BYTES / chunk.size).toInt()) {
                    channel.writeFully(chunk)
                    written.addAndGet(chunk.size.toLong())
                }
            }.channel
        }
        assertNull(download())
        assertTrue(written.get() < 2 * MAX_PBW_DOWNLOAD_BYTES, "${written.get()} bytes were sent")
        waitFor("the error report") { synchronized(reported) { reported.isNotEmpty() } }
        val tooLarge = synchronized(reported) { reported.any { it is UserFacingError.FailedToDownloadPbw && "too large" in it.message } }
        assertTrue(tooLarge, "$reported")
    }

    // Two layers: the download's own ask, and the client's ask at each request it sends (askGateOnEveryHop).
    @Test
    fun theDownloadAsksTheGateAndTheRequestAsksAgain() {
        assertEquals(0L, download()?.let { SystemFileSystem.metadataOrNull(it)?.size })
        assertEquals(listOf(LINK, LINK), synchronized(asked) { asked.toList() })
    }

    @Test
    fun aDownloadTheGateRefusesSendsNoRequest() {
        allowed = { false }
        assertNull(download())
        assertEquals(0, requests.get())
    }

    @Test
    fun theDownloadsOwnRefusalStopsItBeforeTheRequest() {
        allowed = { asks -> asks > 1 }
        assertNull(download())
        assertEquals(0, requests.get())
        assertEquals(listOf(LINK), synchronized(asked) { asked.toList() })
    }

    @Test
    fun aStoredFileIsTheOnlyOneLeftForItsApp() {
        val stored = assertNotNull(download())
        assertEquals(listOf(stored), filesOfApp())
    }

    @Test
    fun aFileIsDroppedWhenItsListingWasReplacedDuringTheDownload() {
        body = { installed = entry("https://files.example.org/b.pbw"); ByteReadChannel(ByteArray(3)) }
        assertNull(download())
        assertEquals(emptyList(), filesOfApp())
    }

    @Test
    fun aFileSideloadedDuringTheDownloadStays() {
        body = {
            cache.addPBWFileForApp(id, "1.0", Buffer().apply { writeString("sideloaded") })
            installed = entry(link = null)
            ByteReadChannel(ByteArray(3))
        }
        assertNull(download())
        val stored = assertNotNull(cache.cachedPbwFile(id, "1.0"))
        assertEquals("sideloaded", SystemFileSystem.source(stored).buffered().use { it.readString() })
        assertEquals(listOf(stored), filesOfApp())
    }

    // The add deletes the app's files once the download has written its temporary file, or after 500 ms.
    @Test
    fun aDownloadThatWaitsForAnAddOfItsOwnListingIsStored() {
        body = {
            val storing = CountDownLatch(1)
            scope.launch {
                FakeLockerAppPermissionDao().storeWithPermissions(id, emptyMap(), undo = {}) {
                    storing.countDown()
                    repeat(25) { if (filesOfApp().isEmpty()) Thread.sleep(20) }
                    cache.deleteApp(id)
                }
            }
            storing.await()
            ByteReadChannel(ByteArray(3))
        }
        val stored = assertNotNull(download())
        assertEquals(listOf(stored), filesOfApp())
    }

    @Test
    fun noAddRunsBetweenTheListingsLastLookupAndTheMove() = runBlocking {
        // Large enough that its write leaves an add time to run.
        body = { ByteReadChannel(ByteArray(1024 * 1024)) }
        val addedAfterTheMove = CompletableDeferred<Boolean>()
        var lookups = 0
        val stored = cache.download(id, "1.0") {
            if (++lookups == 2) {
                scope.launch {
                    FakeLockerAppPermissionDao().storeWithPermissions(id, emptyMap(), undo = {}) {
                        addedAfterTheMove.complete(cache.cachedPbwFile(id, "1.0") != null)
                    }
                }
                withTimeoutOrNull(500.milliseconds) { addedAfterTheMove.await() }
            }
            installed
        }
        assertNotNull(stored)
        assertEquals(2, lookups)
        assertTrue(withTimeout(5.seconds) { addedAfterTheMove.await() }, "an add ran before the file was in place")
    }

    /** What a caller that wants version 1.0 gets when a sideload that stores [stored] held the lock meanwhile. */
    private fun lookupDuringASideloadOf(stored: String): Path? = runBlocking {
        lateinit var lookup: Deferred<Path?>
        FakeLockerAppPermissionDao().storeWithPermissions(id, emptyMap(), undo = {}) {
            lookup = async(start = CoroutineStart.UNDISPATCHED) { cache.storedMeanwhileOrCleared(id, "1.0") { stored } }
            cache.addPBWFileForApp(id, stored, Buffer())
        }
        withTimeout(5.seconds) { lookup.await() }
    }

    @Test
    fun aLookupThatWaitedForASideloadGetsItsFile() {
        val file = assertNotNull(lookupDuringASideloadOf("1.0"))
        assertEquals(listOf(file), filesOfApp())
    }

    @Test
    fun aLookupOfTheEarlierVersionLeavesTheSideloadedFile() {
        assertNull(lookupDuringASideloadOf("2.0"))
        assertEquals(listOf(assertNotNull(cache.cachedPbwFile(id, "2.0"))), filesOfApp())
    }

    @Test
    fun aMissDeletesTheInstalledAppsOtherVersions() = runBlocking {
        cache.addPBWFileForApp(id, "0.9", Buffer())
        assertNull(cache.storedMeanwhileOrCleared(id, "1.0") { "1.0" })
        assertEquals(emptyList(), filesOfApp())
    }

    private val folder by lazy {
        cache.addPBWFileForApp(Uuid.random(), "1.0", Buffer())
        assertNotNull(cache.cachedPbwPaths().first().parent)
    }

    /** Everything the cache folder holds for the app, unfinished downloads included. */
    private fun filesOfApp(): List<Path> = SystemFileSystem.list(folder).filter { it.name.startsWith("$id") }

    private fun entry(link: String?) = LockerEntry(
        id = id, version = "1.0", title = "Store Test", type = "watchface", developerName = "", configurable = false,
        pbwVersionCode = "", platforms = emptyList(),
        appstoreData = link?.let {
            LockerEntryAppstoreData(
                hearts = 0, developerId = "", timelineEnabled = false, removeLink = "", shareLink = "", pbwLink = it,
                userToken = null, sourceLink = null, storeId = null,
            )
        },
    )

    private companion object {
        const val LINK = "https://files.example.org/a.pbw"
    }
}
