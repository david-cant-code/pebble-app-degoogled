package com.anopticlabs.gravel.rebble

import com.russhwolf.settings.MapSettings
import coredevices.pebble.ui.WHATS_NEW_VERSION
import coredevices.util.CoreConfig
import coredevices.util.models.CactusSTTMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RebbleAccountNoticeTest {
    private val posted = mutableListOf<Pair<String, String>>()
    private var cancelled = 0

    private fun notice(settings: MapSettings) =
        RebbleAccountNotice(settings, notify = { title, text -> posted += title to text }, cancelNotification = { cancelled++ })

    @Test
    fun theTextForEachCase() {
        val cases = listOf(
            Triple(RebbleAccountFindings(signIn = true, speech = false), LocalSpeech.NeedsModel, "$GONE $DELETED\n\n$STORE"),
            Triple(RebbleAccountFindings(signIn = false, speech = false), LocalSpeech.Ready, "$GONE\n\n$STORE"),
            Triple(RebbleAccountFindings(signIn = false, speech = true), LocalSpeech.Ready, "$GONE\n\n$MOVED\n\n$STORE"),
            Triple(
                RebbleAccountFindings(signIn = true, speech = true),
                LocalSpeech.NeedsModel,
                "$GONE $DELETED\n\n$MOVED $NEEDS_MODEL DOWNLOAD\n\n$STORE",
            ),
            Triple(
                RebbleAccountFindings(signIn = true, speech = true),
                LocalSpeech.Unsupported,
                "$GONE $DELETED\n\n$MOVED $UNSUPPORTED\n\n$STORE",
            ),
        )
        for ((found, local, expected) in cases) {
            assertEquals(expected, rebbleAccountNoticeText(found, local, "DOWNLOAD"), "$found $local")
        }
        assertEquals(
            "$GONE\n\n$MOVED $NEEDS_MODEL\n\n$STORE",
            rebbleAccountNoticeText(RebbleAccountFindings(signIn = false, speech = true), LocalSpeech.NeedsModel, null),
        )
    }

    @Test
    fun theDownloadSentences() {
        assertEquals(
            "Download the one recommended for this phone (141 MB) now, or later in Settings > AI > Speech Recognition > " +
                "Manage Offline Models.",
            rebbleAccountNoticeDownload(141),
        )
        assertEquals("Tap this notification to download one.", REBBLE_ACCOUNT_NOTIFICATION_DOWNLOAD)
        assertEquals("Downloading the voice model. This may take a few minutes.", REBBLE_ACCOUNT_NOTICE_DOWNLOADING)
        assertEquals("Rebble sign-in and dictation are gone", REBBLE_ACCOUNT_NOTICE_TITLE)
    }

    @Test
    fun localSpeechFollowsTheEngineAndTheSelectedModel() {
        assertEquals(LocalSpeech.Ready, localSpeech(whisperSupported = true, selectedModelInstalled = true))
        assertEquals(LocalSpeech.NeedsModel, localSpeech(whisperSupported = true, selectedModelInstalled = false))
        assertEquals(LocalSpeech.Unsupported, localSpeech(whisperSupported = false, selectedModelInstalled = false))
        assertEquals(LocalSpeech.Unsupported, localSpeech(whisperSupported = false, selectedModelInstalled = true))
    }

    @Test
    fun theDictationPartShowsOnlyWhileLocalOnlyIsSelected() {
        val found = RebbleAccountFindings(signIn = true, speech = true)
        assertEquals(found, found.shownFor(CactusSTTMode.LocalOnly))
        for (mode in CactusSTTMode.entries - CactusSTTMode.LocalOnly) {
            assertEquals(RebbleAccountFindings(signIn = true, speech = false), found.shownFor(mode), "mode $mode")
        }
        val signInOnly = RebbleAccountFindings(signIn = true, speech = false)
        assertEquals(signInOnly, signInOnly.shownFor(CactusSTTMode.LocalOnly))
    }

    @Test
    fun thePopupWaitsForTheAnnouncementAndWhatTheRefusedDownloadPopupWaitsFor() {
        val seen = CoreConfig(lastSeenWhatsNewVersion = WHATS_NEW_VERSION, fetchWeather = true, weatherAgreed = true)
        assertTrue(rebbleAccountNoticeDue(ready = true, onboarded = true, seen))
        assertFalse(rebbleAccountNoticeDue(ready = false, onboarded = true, seen))
        assertFalse(rebbleAccountNoticeDue(ready = true, onboarded = false, seen))
        assertFalse(rebbleAccountNoticeDue(ready = true, onboarded = true, seen.copy(lastSeenWhatsNewVersion = WHATS_NEW_VERSION - 1)))
        assertFalse(rebbleAccountNoticeDue(ready = true, onboarded = true, seen.copy(weatherAgreed = false)))
    }

    @Test
    fun aDownloadIsOfferedOnlyForAMovedSettingThatNeedsAModel() {
        val moved = RebbleAccountFindings(signIn = false, speech = true)
        val notMoved = RebbleAccountFindings(signIn = true, speech = false)
        assertTrue(offersDownload(moved, LocalSpeech.NeedsModel))
        assertFalse(offersDownload(moved, LocalSpeech.Ready))
        assertFalse(offersDownload(moved, LocalSpeech.Unsupported))
        for (local in LocalSpeech.entries) assertFalse(offersDownload(notMoved, local), "$local")
    }

    @Test
    fun nothingIsOwedUntilOwe() {
        val notice = notice(MapSettings())
        assertNull(notice.owed.value)
        notice.announce(LocalSpeech.Ready, CactusSTTMode.LocalOnly)
        assertEquals(emptyList(), posted)
    }

    @Test
    fun whatIsOwedAddsUpAndOutlivesTheProcess() {
        val settings = MapSettings()
        val notice = notice(settings)

        notice.owe()
        assertEquals(RebbleAccountFindings(signIn = false, speech = false), notice.owed.value)
        notice.owe(speech = true)
        notice.owe(signIn = true)
        notice.owe()

        assertEquals(RebbleAccountFindings(signIn = true, speech = true), notice.owed.value)
        assertEquals(RebbleAccountFindings(signIn = true, speech = true), notice(settings).owed.value)
    }

    @Test
    fun theNotificationGoesOutOnceWithTheNotificationsSentence() {
        val settings = MapSettings()
        val notice = notice(settings)
        notice.owe(signIn = true, speech = true)

        notice.announce(LocalSpeech.NeedsModel, CactusSTTMode.LocalOnly)
        notice.announce(LocalSpeech.NeedsModel, CactusSTTMode.LocalOnly)
        notice(settings).announce(LocalSpeech.NeedsModel, CactusSTTMode.LocalOnly)

        assertEquals(
            listOf(REBBLE_ACCOUNT_NOTICE_TITLE to "$GONE $DELETED\n\n$MOVED $NEEDS_MODEL $TAP\n\n$STORE"),
            posted,
        )
    }

    @Test
    fun theNotificationIsPostedBeforeItIsRecordedAsSent() {
        val settings = MapSettings()
        RebbleAccountNotice(settings, notify = { _, _ -> }, cancelNotification = {}).owe(signIn = true)
        val recordedWhenPosted = mutableListOf<Boolean>()
        val notice = RebbleAccountNotice(
            settings,
            notify = { _, _ -> recordedWhenPosted += settings.getBoolean("rebble_account_notice_notified", false) },
            cancelNotification = {},
        )

        notice.announce(LocalSpeech.Ready, CactusSTTMode.LocalOnly)

        assertEquals(listOf(false), recordedWhenPosted)
        assertTrue(settings.getBoolean("rebble_account_notice_notified", false))
    }

    @Test
    fun theNotificationLeavesOutTheDictationPartWhenTheModeIsNoLongerLocalOnly() {
        val notice = notice(MapSettings())
        notice.owe(signIn = true, speech = true)

        notice.announce(LocalSpeech.NeedsModel, CactusSTTMode.RemoteOnly)

        assertEquals(listOf(REBBLE_ACCOUNT_NOTICE_TITLE to "$GONE $DELETED\n\n$STORE"), posted)
    }

    @Test
    fun theNoticeIsReadyOnlyAfterAnnounceInEachProcessAndAfterItsNotification() {
        val settings = MapSettings()
        val notice = notice(settings)
        notice.owe(signIn = true)
        assertFalse(notice.ready.value)

        val readyWhenPosted = mutableListOf<Boolean>()
        lateinit var watched: RebbleAccountNotice
        watched = RebbleAccountNotice(settings, notify = { _, _ -> readyWhenPosted += watched.ready.value }, cancelNotification = {})
        watched.announce(LocalSpeech.Ready, CactusSTTMode.LocalOnly)
        assertEquals(listOf(false), readyWhenPosted)
        assertTrue(watched.ready.value)

        val nextProcess = notice(settings)
        assertFalse(nextProcess.ready.value)
        nextProcess.announce(LocalSpeech.Ready, CactusSTTMode.LocalOnly)
        assertTrue(nextProcess.ready.value)
        assertEquals(emptyList(), posted)
    }

    @Test
    fun closingEndsTheNoticeForGood() {
        val settings = MapSettings()
        val notice = notice(settings)
        notice.owe(signIn = true)

        notice.close()

        assertNull(notice.owed.value)
        assertEquals(1, cancelled)
        val closedKeys = settings.keys.toSet()
        notice.owe(signIn = true, speech = true)
        notice(settings).owe(signIn = true)
        assertEquals(closedKeys, settings.keys, "owe() stored something after close")
        assertNull(notice.owed.value)
        assertNull(notice(settings).owed.value)
        notice(settings).announce(LocalSpeech.Ready, CactusSTTMode.LocalOnly)
        assertEquals(emptyList(), posted)
    }

    private companion object {
        const val GONE = "Gravel no longer signs in to Rebble or offers Rebble dictation."
        const val DELETED = "Gravel deleted the Rebble sign-in data stored on this phone."
        const val MOVED = "Your speech recognition setting was a Rebble option, so it is now Local Only, which turns " +
            "speech into text on this phone."
        const val NEEDS_MODEL = "Local Only needs a voice model, which this phone doesn't have yet, so watch dictation " +
            "won't work until one is downloaded."
        const val UNSUPPORTED = "This phone can't run Local Only, so watch dictation won't work until you set up your " +
            "own transcription server under Self-hosted Server in Settings > AI > Speech Recognition and choose Server " +
            "Only there."
        const val STORE = "The Rebble App Store is off, and it now works without signing in. To turn it on, go to " +
            "Settings > Apps > Configure Appstore Sources. It runs on Google Cloud, so Gravel shows what Google gets " +
            "before the store turns on."
        const val TAP = "Tap this notification to download one."
    }
}
