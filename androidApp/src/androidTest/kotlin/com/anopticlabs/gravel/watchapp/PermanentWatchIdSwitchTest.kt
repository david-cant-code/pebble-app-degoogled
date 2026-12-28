package com.anopticlabs.gravel.watchapp

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import coredevices.pebble.ui.WatchappPermissionControls
import coredevices.pebble.ui.WatchappPermissionListRow
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.Location
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.Network
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.PermanentWatchId
import io.rebble.libpebblecommon.locker.PermissionSetting
import io.rebble.libpebblecommon.locker.PermissionSetting.Allow
import io.rebble.libpebblecommon.locker.PermissionSetting.Deny
import io.rebble.libpebblecommon.locker.PermissionSetting.FollowGlobal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.koin.mp.KoinPlatform
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

/**
 * The permanent watch ID switch in an app page's controls and the app list's row, against the running app's stored
 * permissions, for an app that is not installed.
 *
 * Run with:
 * adb shell am instrument -w -r -e class \
 *   com.anopticlabs.gravel.watchapp.PermanentWatchIdSwitchTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
class PermanentWatchIdSwitchTest {

    @get:Rule
    val compose = createComposeRule()

    private val app = Uuid.random()
    private val libPebble = KoinPlatform.getKoin().get<LibPebble>()

    // With internet access off, a notice can appear above the switch and move it while a test taps it. The app list's
    // row shows both settings, so neither is left to the phone's defaults.
    @Before
    fun allowInternetAndDenyLocation() = runBlocking {
        libPebble.setWatchappPermission(app, Network, Allow)
        libPebble.setWatchappPermission(app, Location, Deny)
    }

    @After
    fun removeSettings() = runBlocking {
        libPebble.setWatchappPermission(app, Network, FollowGlobal)
        libPebble.setWatchappPermission(app, Location, FollowGlobal)
        libPebble.setWatchappPermission(app, PermanentWatchId, FollowGlobal)
    }

    private fun stored(): PermissionSetting = runBlocking { libPebble.watchappPermissionSetting(app, PermanentWatchId).first() }

    // The controls' one switch: Internet access and Location are segmented buttons or radio buttons.
    private fun switch() = compose.onNode(isToggleable())

    private fun showControls() = compose.setContent {
        Column(Modifier.verticalScroll(rememberScrollState())) { WatchappPermissionControls(app) }
    }

    private fun awaitStored(setting: PermissionSetting) = compose.waitUntil(5_000) { stored() == setting }

    // The screen follows the stored setting from a database thread, which waitForIdle does not wait for.
    private fun awaitShown(on: Boolean) = compose.waitUntil(5_000) {
        runCatching { if (on) switch().assertIsOn() else switch().assertIsOff() }.isSuccess
    }

    @Test
    fun turningItOnAsksFirst() {
        showControls()
        switch().performScrollTo().assertIsOff().performClick()
        compose.onNodeWithText("Use your permanent watch ID?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Use your permanent watch ID?").assertDoesNotExist()
        // A setting stored by mistake would arrive from a database thread.
        repeat(10) {
            Thread.sleep(100)
            compose.waitForIdle()
            assertEquals(FollowGlobal, stored())
        }
        switch().assertIsOff()

        switch().performClick()
        assertEquals(FollowGlobal, stored())
        compose.onNodeWithText("Turn on").performClick()
        awaitStored(Allow)
        compose.onNodeWithText("Use your permanent watch ID?").assertDoesNotExist()
        awaitShown(on = true)
    }

    @Test
    fun turningItOffDoesNotAsk() {
        runBlocking { libPebble.setWatchappPermission(app, PermanentWatchId, Allow) }
        showControls()
        awaitShown(on = true)
        switch().performScrollTo().performClick()
        compose.onNodeWithText("Use your permanent watch ID?").assertDoesNotExist()
        awaitStored(FollowGlobal)
        awaitShown(on = false)
    }

    @Test
    fun theAppListNamesItOnlyWhileItIsOn() {
        fun awaitRow(text: String) = compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.setContent { WatchappPermissionListRow(app, "Clock", libPebble) {} }
        awaitRow("Internet: On   •   Location: Off")

        runBlocking { libPebble.setWatchappPermission(app, PermanentWatchId, Allow) }
        awaitRow("Internet: On   •   Location: Off   •   Permanent watch ID: On")
    }
}
