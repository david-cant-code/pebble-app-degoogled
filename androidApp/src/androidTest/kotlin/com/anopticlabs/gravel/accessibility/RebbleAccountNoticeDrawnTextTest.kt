package com.anopticlabs.gravel.accessibility

import com.anopticlabs.gravel.rebble.LocalSpeech
import com.anopticlabs.gravel.rebble.RebbleAccountFindings
import com.anopticlabs.gravel.rebble.RebbleAccountNoticeContent
import com.anopticlabs.gravel.rebble.rebbleAccountNoticeDownload
import com.anopticlabs.gravel.rebble.rebbleAccountNoticeText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * The notice an update that removed Rebble sign-in and dictation leaves, in each of its states.
 *
 * Run with:
 * adb shell am instrument -w -e class com.anopticlabs.gravel.accessibility.RebbleAccountNoticeDrawnTextTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(Parameterized::class)
class RebbleAccountNoticeDrawnTextTest(check: DrawnCheck) {

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun checks() = DrawnCheck.entries
    }

    @get:Rule
    val drawn = DrawnText(check)

    private val everything = RebbleAccountFindings(signIn = true, speech = true)

    @Test
    fun withTheDownloadButton() {
        val text = rebbleAccountNoticeText(everything, LocalSpeech.NeedsModel, rebbleAccountNoticeDownload(465))
        drawn.setContent { RebbleAccountNoticeContent(text, downloading = false, failed = false, {}, onDownload = {}, {}) }
        drawn.assertReadable()
    }

    @Test
    fun onAPhoneThatCannotRunLocalOnly() {
        val text = rebbleAccountNoticeText(everything, LocalSpeech.Unsupported, null)
        drawn.setContent { RebbleAccountNoticeContent(text, downloading = false, failed = false, {}, onDownload = null, {}) }
        drawn.assertReadable()
    }

    @Test
    fun whileTheModelDownloads() {
        drawn.setContent { RebbleAccountNoticeContent("", downloading = true, failed = false, {}, onDownload = {}, {}) }
        drawn.assertReadable()
    }

    @Test
    fun afterTheDownloadFailed() {
        drawn.setContent { RebbleAccountNoticeContent("", downloading = false, failed = true, {}, onDownload = {}, {}) }
        drawn.assertReadable()
    }
}
