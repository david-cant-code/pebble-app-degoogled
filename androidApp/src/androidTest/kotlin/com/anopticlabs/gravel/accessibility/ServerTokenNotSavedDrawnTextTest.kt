package com.anopticlabs.gravel.accessibility

import android.os.SystemClock
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.russhwolf.settings.MapSettings
import coredevices.pebble.ui.SERVER_TOKEN_NOT_SAVED
import coredevices.pebble.ui.SelfHostedServerDialog
import coredevices.util.CoreConfig
import coredevices.util.CoreConfigHolder
import coredevices.util.security.DecryptResult
import coredevices.util.security.SecretCipher
import coredevices.util.transcription.SelfHostedServerStore
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.koin.mp.KoinPlatform
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The server dialog when Save cannot store the token: it stays open with the message in view and readable until an edit,
 * a test or a forgotten certificate, and a later Save goes through.
 *
 * Run with:
 * adb shell am instrument -w -e class com.anopticlabs.gravel.accessibility.ServerTokenNotSavedDrawnTextTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(Parameterized::class)
class ServerTokenNotSavedDrawnTextTest(check: DrawnCheck) {

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun checks() = DrawnCheck.entries
    }

    @get:Rule
    val drawn = DrawnText(check)

    private class Cipher : SecretCipher {
        var failing = true
        override fun encrypt(plaintext: String): String? = if (failing) null else "enc:$plaintext"
        override fun decrypt(stored: String) = DecryptResult.Success(stored.removePrefix("enc:"))
    }

    private val cipher = Cipher()
    private val holder = CoreConfigHolder(CoreConfig(), MapSettings(), Json { ignoreUnknownKeys = true })
    private val store = SelfHostedServerStore(MapSettings(), cipher)
    private var dismissed = 0

    private fun showDialog() =
        drawn.setContent { SelfHostedServerDialog({ dismissed++ }, holder, store, KoinPlatform.getKoin().get()) }

    // Typing opens or resizes the keyboard, which moves the dialog outside the test clock: Save is tapped once it is still.
    private fun tapSave() {
        val save = drawn.compose.onNodeWithText("Save")
        var top = Float.NaN
        var since = 0L
        drawn.compose.waitUntil(10_000) {
            val now = save.fetchSemanticsNode().positionOnScreen.y
            if (now != top) since = SystemClock.uptimeMillis()
            top = now
            SystemClock.uptimeMillis() - since >= 500
        }
        save.performClick()
    }

    private fun assertMessageWhollyInView() {
        val message = drawn.compose.onNodeWithText(SERVER_TOKEN_NOT_SAVED).fetchSemanticsNode()
        assertEquals(message.size.height.toFloat(), message.boundsInRoot.height, "the message's height in view")
    }

    @Test
    fun saveSaysTheTokenWasNotStoredAndCanBeTriedAgain() {
        showDialog()
        val compose = drawn.compose
        compose.onNodeWithText("Server URL").performTextInput("https://stt.example.net/inference")
        compose.onNodeWithText("Bearer token (optional)").performScrollTo().performTextInput("tok")

        tapSave()
        assertMessageWhollyInView()
        compose.onNodeWithText("Server URL").performScrollTo()
        tapSave()
        assertMessageWhollyInView()
        assertEquals(0, dismissed)
        assertNull(holder.config.value.sttConfig.serverUrl)
        // At font size 2.0 the token field's label covers the model field's hint, so only the message counts there.
        val findings = if (drawn.check == DrawnCheck.FONT) drawn.fontFailures().filter { SERVER_TOKEN_NOT_SAVED in it } else drawn.contrastFailures()
        assertEquals(emptyList(), findings)

        for (field in listOf("Server URL", "Model name (optional)", "Bearer token (optional)")) {
            compose.onNodeWithText(field).performScrollTo().performTextInput("x")
            compose.onNodeWithText(SERVER_TOKEN_NOT_SAVED).assertDoesNotExist()
            tapSave()
            assertMessageWhollyInView()
        }

        cipher.failing = false
        tapSave()
        compose.runOnIdle { assertEquals(1, dismissed) }
        assertEquals("tokx", store.tokenFor("stt.example.net:443"))
    }

    private fun saveServer(url: String) =
        holder.update(CoreConfig().let { it.copy(sttConfig = it.sttConfig.copy(serverUrl = url)) })

    @Test
    fun forgettingTheCertificateTakesTheMessageAway() {
        store.trust("stt.example.net:443", "AB:CD")
        saveServer("https://stt.example.net/inference")
        showDialog()
        val compose = drawn.compose
        compose.onNodeWithText("Bearer token (optional)").performScrollTo().performTextInput("tok")
        tapSave()
        assertMessageWhollyInView()

        compose.onNodeWithText("Forget trusted certificate").performScrollTo().performClick()
        compose.onNodeWithText(SERVER_TOKEN_NOT_SAVED).assertDoesNotExist()
        assertNull(store.pinnedFingerprint("stt.example.net:443"))
    }

    @Test
    fun testingTheConnectionTakesTheMessageAway() {
        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        saveServer("https://127.0.0.1:$closedPort/inference")
        showDialog()
        val compose = drawn.compose
        compose.onNodeWithText("Bearer token (optional)").performScrollTo().performTextInput("tok")
        tapSave()
        assertMessageWhollyInView()

        compose.onNodeWithText("Test connection").performScrollTo().performClick()
        compose.onNodeWithText(SERVER_TOKEN_NOT_SAVED).assertDoesNotExist()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Could not connect", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(SERVER_TOKEN_NOT_SAVED).assertDoesNotExist()
    }

    @Test
    fun clearingTheSavedTokenTakesTheMessageAway() {
        cipher.failing = false
        store.setToken("stt.example.net:443", "tok")
        saveServer("https://stt.example.net/inference")
        cipher.failing = true
        showDialog()
        val compose = drawn.compose
        compose.onNodeWithText("Bearer token (saved; type to replace)").performScrollTo().performTextInput("new")
        tapSave()
        assertMessageWhollyInView()
        assertEquals("tok", store.tokenFor("stt.example.net:443"))

        compose.onNodeWithText("Clear saved token").performScrollTo().performClick()
        compose.onNodeWithText(SERVER_TOKEN_NOT_SAVED).assertDoesNotExist()
        tapSave()
        compose.runOnIdle { assertEquals(1, dismissed) }
        assertNull(store.storedToken())
    }
}
