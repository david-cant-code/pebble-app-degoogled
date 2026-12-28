package com.anopticlabs.gravel.dictation

import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.russhwolf.settings.MapSettings
import coredevices.pebble.ui.SelfHostedServerDialog
import coredevices.util.CoreConfig
import coredevices.util.CoreConfigHolder
import coredevices.util.security.DecryptResult
import coredevices.util.security.SecretCipher
import coredevices.util.transcription.SelfHostedServerStore
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.koin.mp.KoinPlatform
import kotlin.test.assertEquals

/**
 * What the keyboard is told about the server dialog's fields.
 *
 * Run with:
 * adb shell am instrument -w -e class com.anopticlabs.gravel.dictation.ServerTokenKeyboardTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
class ServerTokenKeyboardTest {

    @get:Rule
    val compose = createComposeRule()

    private object PlainCipher : SecretCipher {
        override fun encrypt(plaintext: String) = plaintext
        override fun decrypt(stored: String) = DecryptResult.Success(stored)
    }

    private fun views(view: View): List<View> =
        listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()

    private fun showDialog() {
        val holder = CoreConfigHolder(CoreConfig(), MapSettings(), Json { ignoreUnknownKeys = true })
        compose.setContent {
            SelfHostedServerDialog({}, holder, SelfHostedServerStore(MapSettings(), PlainCipher), KoinPlatform.getKoin().get())
        }
    }

    /** The [EditorInfo] of the field named [label] once it is tapped, from the view the keyboard would ask. */
    private fun editorInfo(label: String): EditorInfo {
        compose.onNodeWithText(label).performScrollTo().performClick()
        compose.waitForIdle()
        return compose.runOnUiThread(::focusedEditorInfo)
    }

    private fun focusedEditorInfo(): EditorInfo {
        val editor = WindowInspector.getGlobalWindowViews().flatMap(::views).single { it.isFocused && it.onCheckIsTextEditor() }
        return EditorInfo().also { editor.onCreateInputConnection(it) }
    }

    @Test
    fun theTokenFieldIsAPasswordFieldWithoutCorrection() {
        showDialog()
        val info = editorInfo("Bearer token (optional)")
        val typeAndVariation = info.inputType and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION)
        assertEquals(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, typeAndVariation, "a password field")
        assertEquals(0, info.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT, "corrected")
    }

    @Test
    fun theKeyboardIsAskedNotToLearnFromAnyField() {
        showDialog()
        for (label in listOf("Server URL", "Model name (optional)", "Bearer token (optional)")) {
            assertEquals(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING, editorInfo(label).imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING, label)
        }
    }
}
