package com.anopticlabs.gravel.rebble

import android.Manifest
import android.app.NotificationManager
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.espresso.Espresso
import com.russhwolf.settings.Settings
import coredevices.util.CoreConfigHolder
import coredevices.util.models.CactusSTTMode
import coredevices.whisper.isWhisperSupported
import org.junit.After
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.koin.mp.KoinPlatform
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The running app's notice for an update that removed Rebble sign-in and dictation: its binding's notification and the
 * popup the app root shows. Needs a phone past setup, with What's New seen and no weather question owed; the test of
 * the Download offer and Back skips on a phone that can't run whisper. Puts the notice's stored keys and the speech
 * settings back after each test; the running app's notice stays closed until its process restarts, and a notification
 * it takes away for a notice the phone owed does not come back.
 */
class RebbleAccountNoticeGraphTest {
    @get:Rule
    val postNotifications: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val koin = KoinPlatform.getKoin()
    private val settings = koin.get<Settings>()
    private val notice = koin.get<RebbleAccountNotice>()
    private val configHolder = koin.get<CoreConfigHolder>()
    private val savedConfig = configHolder.config.value
    private var saved = emptyMap<String, Boolean>()

    private fun noticeKeys() = settings.keys.filter { it.startsWith("rebble_account_notice") }

    @Before
    fun clearTheNotice() {
        saved = noticeKeys().associateWith { settings.getBoolean(it, false) }
        noticeKeys().forEach { settings.remove(it) }
    }

    @After
    fun putTheNoticeBack() {
        notice.close()
        noticeKeys().forEach { settings.remove(it) }
        saved.forEach { (key, value) -> settings.putBoolean(key, value) }
        configHolder.update(configHolder.config.value.copy(sttConfig = savedConfig.sttConfig))
    }

    @Test
    fun theBindingPostsItsNotificationAndClosingTakesItAway() {
        notice.owe(signIn = true)
        notice.announce(LocalSpeech.Ready, CactusSTTMode.LocalOnly)
        assertTrue(awaitNotification(present = true), "no notification was posted")

        notice.close()

        assertNull(notice.owed.value)
        assertTrue(awaitNotification(present = false), "closing left the notification up")
    }

    @Test
    fun thePopupShowsWhatIsOwedAndOkClosesIt() {
        notice.owe(signIn = true)
        notice.announce(LocalSpeech.Ready, CactusSTTMode.LocalOnly)
        compose.setContent { RebbleAccountNoticeDialog() }

        // The popup waits for a disk read on another thread.
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(REBBLE_ACCOUNT_NOTICE_TITLE)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(
            rebbleAccountNoticeText(RebbleAccountFindings(signIn = true, speech = false), LocalSpeech.Ready, null),
        ).assertExists()
        compose.onNodeWithText("OK").performClick()
        compose.waitForIdle()

        assertNull(notice.owed.value)
        compose.onNodeWithText(REBBLE_ACCOUNT_NOTICE_TITLE).assertDoesNotExist()
        assertTrue(awaitNotification(present = false), "OK left the notification up")
    }

    @Test
    fun aMovedSettingWithoutItsModelIsOfferedTheDownloadAndBackLeavesThePopupOpen() {
        Assume.assumeTrue("engine unsupported on this device", isWhisperSupported())
        val config = configHolder.config.value
        configHolder.update(config.copy(sttConfig = config.sttConfig.copy(mode = CactusSTTMode.LocalOnly, modelName = null)))
        notice.owe(speech = true)
        notice.announce(LocalSpeech.NeedsModel, CactusSTTMode.LocalOnly)
        compose.setContent { RebbleAccountNoticeDialog() }

        // The offer waits for the speed probe and the model list.
        compose.waitUntil(60_000) { compose.onAllNodes(hasText("Download")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("MB) now, or later in Settings > AI > Speech Recognition", substring = true).assertExists()
        Espresso.pressBackUnconditionally()
        compose.waitForIdle()
        compose.onNodeWithText(REBBLE_ACCOUNT_NOTICE_TITLE).assertExists()

        compose.onNodeWithText("OK").performClick()
        compose.waitForIdle()
        assertNull(notice.owed.value)
    }

    private fun awaitNotification(present: Boolean): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            val shown = manager.activeNotifications.any {
                it.id == REBBLE_ACCOUNT_NOTIFICATION_ID &&
                    it.notification.extras.getCharSequence("android.title") == REBBLE_ACCOUNT_NOTICE_TITLE
            }
            if (shown == present) return true
            Thread.sleep(100)
        }
        return false
    }
}
