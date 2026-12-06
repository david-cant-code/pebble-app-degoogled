package com.anopticlabs.gravel.logging

import android.net.Uri
import co.touchlab.kermit.Logger
import androidx.test.platform.app.InstrumentationRegistry
import com.anopticlabs.gravel.app.emptyLogCopies
import com.anopticlabs.gravel.app.routeForLog
import coredevices.coreapp.util.FileLogWriter
import coredevices.coreapp.util.getLogsCacheDir
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import org.junit.Test
import org.koin.mp.KoinPlatform
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Runs against the app's own log, which it empties. */
class LogClearTest {
    private fun file(name: String) = Path(getLogsCacheDir() + "/" + name)

    private fun read(path: Path) = SystemFileSystem.source(path).buffered().use { it.readString() }

    @Test
    fun emptyLogCopiesEmptiesTheLogAndDeletesItsCopies() = runBlocking {
        val writer = KoinPlatform.getKoin().get<FileLogWriter>()
        val marker = "log-clear-test-${System.nanoTime()}"
        Logger.i { marker }
        var logged = false
        repeat(50) {
            if (!logged) {
                logged = marker in read(writer.dumpLogs())
                if (!logged) delay(100)
            }
        }
        assertTrue(logged, "the marker never reached the log")
        SystemFileSystem.sink(file("previous.log.gz")).buffered().use { it.writeString(marker) }
        val exports = Path(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.resolve("bugreports-log-clear-test").path)
        SystemFileSystem.createDirectories(exports)
        val export = Path(exports, "bug-report-test.zip")
        SystemFileSystem.sink(export).buffered().use { it.writeString(marker) }

        assertTrue(emptyLogCopies(writer) { exports })

        assertFalse(SystemFileSystem.exists(file("previous.log.gz")))
        assertFalse(SystemFileSystem.exists(file("upload.log")))
        assertFalse(SystemFileSystem.exists(export))
        assertFalse(marker in read(writer.dumpLogs()))
        SystemFileSystem.delete(exports)
    }

    @Test
    fun emptyLogCopiesReportsAnExportsFailure() = runBlocking {
        val writer = KoinPlatform.getKoin().get<FileLogWriter>()
        assertFalse(emptyLogCopies(writer) { error("no exports directory") })
    }

    // NavUri is android.net.Uri on Android (navigation-common 2.9.7, NavUri.kt, `NavUri(String)`).
    @Test
    fun aNavigationLinkIsLoggedByHostOnly() {
        assertEquals("pebble://custom-boot-config-url", routeForLog(Uri.parse("pebble://custom-boot-config-url/x%3Faccess_token%3Dsecret")))
    }
}
