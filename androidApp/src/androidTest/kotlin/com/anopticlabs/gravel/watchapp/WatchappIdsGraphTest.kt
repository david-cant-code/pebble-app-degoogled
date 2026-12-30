package com.anopticlabs.gravel.watchapp

import androidx.test.platform.app.InstrumentationRegistry
import com.anopticlabs.gravel.pkjs.HmacWatchappIds
import coredevices.coreapp.ui.screens.BugReportGenerationParams
import coredevices.coreapp.ui.screens.BugReportProcessor
import coredevices.coreapp.ui.screens.BugReportState
import io.rebble.libpebblecommon.connection.LibPebble
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.koin.mp.KoinPlatform
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/**
 * The running app's watchapp IDs, read through LibPebble's account token, which it takes from JsTokenUtil; libpebble3's
 * own Koin context is not reachable from here. The file name is spelled out: a rename would give every app new IDs.
 */
class WatchappIdsGraphTest {
    private val appA = Uuid.parse("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")
    private val appB = Uuid.parse("1b2c3d4e-5f6a-4b7c-9d8e-0f1a2b3c4d5e")
    private val secretFile =
        File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "watchapp_id_secret")

    private fun accountId(app: Uuid) = runBlocking { KoinPlatform.getKoin().get<LibPebble>().getAccountToken(app) }

    @Test
    fun theAppGivesEachWatchappItsOwnAccountIdFromTheSecretInItsFiles() {
        val idA = accountId(appA)

        assertEquals(32L, secretFile.length())
        assertEquals(HmacWatchappIds { secretFile.readBytes() }.accountId(appA), idA)
        assertEquals(idA, accountId(appA))
        assertNotEquals(idA, accountId(appB))
    }

    @Test
    fun aSharedBugReportHoldsNoCopyOfTheSecret() = runBlocking {
        accountId(appA)
        val secret = secretFile.readBytes()
        assertEquals(32, secret.size)
        val asHex = secret.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        val params = BugReportGenerationParams(
            userMessage = "watchapp ID secret test", userName = null, userEmail = null, screenContext = "",
            attachments = emptyList(), sendRecording = false, sendRecentRecordings = false, expOutputPath = null,
            imageAttachments = emptyList(), fetchPebbleLogs = false, fetchPebbleCoreDump = false,
            includeExperimentalDebugInfo = false, shareLocally = true,
        )

        val shared = withTimeout(60.seconds) {
            KoinPlatform.getKoin().get<BugReportProcessor>().newBugReport(params)
                .filterIsInstance<BugReportState.ReadyToShare>().first()
        }

        val export = File(shared.file.toString())
        try {
            ZipFile(export).use { zip ->
                val entries = zip.entries().toList()
                assertTrue(entries.any { it.name == "full_logs.txt" }, "not the bug report: ${entries.map { it.name }}")
                entries.forEach { entry ->
                    val content = zip.getInputStream(entry).use { it.readBytes() }
                    // ISO-8859-1 maps each byte to one character, so the search is over the raw bytes.
                    val text = content.toString(Charsets.ISO_8859_1)
                    assertFalse(secret.toString(Charsets.ISO_8859_1) in text, "${entry.name} holds the secret")
                    assertFalse(asHex in text.lowercase(), "${entry.name} holds the secret in hex")
                }
            }
        } finally {
            export.delete()
        }
    }
}
