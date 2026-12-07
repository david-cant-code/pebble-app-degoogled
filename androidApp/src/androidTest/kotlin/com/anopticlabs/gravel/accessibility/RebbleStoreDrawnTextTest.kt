package com.anopticlabs.gravel.accessibility

import com.anopticlabs.gravel.rebble.RebbleDownloadNoticeContent
import com.anopticlabs.gravel.rebble.RebbleStoreTurnOnDialog
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * The popup that asks before the built-in Rebble App Store turns on, and the notice a refused download leaves.
 *
 * Run with:
 * adb shell am instrument -w -e class com.anopticlabs.gravel.accessibility.RebbleStoreDrawnTextTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(Parameterized::class)
class RebbleStoreDrawnTextTest(check: DrawnCheck) {

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun checks() = DrawnCheck.entries
    }

    @get:Rule
    val drawn = DrawnText(check)

    @Test
    fun turnOnPopup() {
        drawn.setContent { RebbleStoreTurnOnDialog(onTurnOn = {}, onCancel = {}) }
        drawn.assertReadable()
    }

    @Test
    fun downloadNotice() {
        drawn.setContent { RebbleDownloadNoticeContent("Weather Face") {} }
        drawn.assertReadable()
    }
}
