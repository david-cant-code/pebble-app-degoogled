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
import io.rebble.libpebblecommon.locker.StaticLockerPBWCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.SystemFileSystem
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/** A store app's file download through the real PBW cache: the download gate and the size cap. */
class StoreDownloadTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val id = Uuid.random()
    private val requests = AtomicInteger()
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
        cache.download(id, "1.0", LINK, "Store Test")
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

    private companion object {
        const val LINK = "https://files.example.org/a.pbw"
    }
}
