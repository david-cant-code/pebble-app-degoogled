package com.anopticlabs.gravel.install

import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.anopticlabs.gravel.concurrent.Deadlined
import com.anopticlabs.gravel.concurrent.awaitWithin
import com.eygraber.uri.Uri
import io.rebble.libpebblecommon.connection.AppContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.koin.mp.KoinPlatform
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The running app's file reader given links to files Gravel itself can read: its own provider's and a file: link
 * into its cache, both to files that exist, and another app's content link; and a reader whose opener answers after
 * its caller gave up.
 *
 * Run with:
 * adb shell am instrument -w -r -e class \
 *   com.anopticlabs.gravel.install.AndroidIncomingFileReaderTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
class AndroidIncomingFileReaderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val reader = KoinPlatform.getKoin().get<IncomingFileReader>()
    private val logs = File(context.cacheDir, "logs").apply { mkdirs() }
    private val file = File(logs, "incoming-reader-test.pbw").apply { writeBytes(byteArrayOf(1, 2, 3)) }

    @After
    fun deleteFile() {
        file.delete()
    }

    private fun assertRefused(link: String) = runBlocking {
        val uri = Uri.parse(link)
        assertFalse(reader.accepts(uri), link)
        assertNull(reader.displayName(uri), link)
        assertNull(reader.open(uri), link)
    }

    @Test
    fun refusesGravelsOwnProvider() {
        val own = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file).toString()
        context.contentResolver.openInputStream(android.net.Uri.parse(own)).use { assertNotNull(it, "the test file is not served") }
        assertRefused(own)
        assertRefused(own.replace("content://", "content://0@"))
        assertRefused(own.replace("content://", "content://0%40"))
    }

    @Test
    fun refusesFileLinks() {
        assertRefused(android.net.Uri.fromFile(file).toString())
    }

    @Test
    fun acceptsAnotherAppsContentLink() {
        assertTrue(reader.accepts(Uri.parse(OTHER_APPS_LINK)))
    }

    @Test
    fun aStreamThatOpensAfterTheCallerGaveUpIsClosed() = runBlocking<Unit> {
        val started = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val stream = object : InputStream() {
            @Volatile var closed = false
            override fun read() = -1
            override fun close() {
                closed = true
            }
        }
        val slow = AndroidIncomingFileReader(AppContext(context)) {
            started.countDown()
            gate.await()
            stream
        }
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            assertEquals(Deadlined.TimedOut, awaitWithin(scope, 2.seconds, onLate = {}) { slow.open(Uri.parse(OTHER_APPS_LINK)) })
            assertTrue(started.count == 0L, "the opener never ran")
            gate.countDown()
            val deadline = System.currentTimeMillis() + 5_000
            while (!stream.closed) {
                check(System.currentTimeMillis() < deadline) { "the late stream was not closed" }
                Thread.sleep(20)
            }
        } finally {
            gate.countDown()
            scope.cancel()
        }
    }

    private companion object {
        const val OTHER_APPS_LINK = "content://com.android.providers.downloads.documents/document/1"
    }
}
