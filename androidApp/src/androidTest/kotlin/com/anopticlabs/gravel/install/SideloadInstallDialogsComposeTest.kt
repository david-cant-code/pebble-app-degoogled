package com.anopticlabs.gravel.install

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import coredevices.pebble.PebbleDeepLinkHandler
import coredevices.pebble.PendingFirmwareSideload
import coredevices.pebble.ui.FirmwareSideloadDialog
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import io.rebble.libpebblecommon.locker.PermissionSetting
import io.rebble.libpebblecommon.metadata.pbw.appinfo.PbwAppInfo
import io.rebble.libpebblecommon.metadata.pbw.appinfo.Resources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.io.files.Path
import org.junit.Rule
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.uuid.Uuid

/**
 * The install steps as drawn: each confirm button ignores taps until half a second after its step appears in a focused
 * window, and the access step holds the permanent watch ID switch of an app that has it on.
 *
 * Run with:
 * adb shell am instrument -w -r -e class \
 *   com.anopticlabs.gravel.install.SideloadInstallDialogsComposeTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
class SideloadInstallDialogsComposeTest {

    @get:Rule
    val compose = createComposeRule()

    private class Target(
        private val replaces: InstalledApp? = null,
        private val granted: LockerAppPermissionType? = null,
    ) : SideloadTarget {
        var sideloads = 0
        override suspend fun installedApp(id: Uuid): InstalledApp? = replaces
        override suspend fun permissionSetting(id: Uuid, type: LockerAppPermissionType) =
            if (type == granted) PermissionSetting.Allow else PermissionSetting.FollowGlobal
        override fun classicPebbleKitOn() = false
        override suspend fun sideload(file: Path, permissions: Map<LockerAppPermissionType, PermissionSetting>): Boolean {
            sideloads++
            return true
        }
        var languageInstalls = 0
        override fun languageWatch(): LanguageWatch? = LanguageWatch("watch", "Time 2")
        override fun installLanguagePack(watchId: String, file: Path, name: String): Boolean {
            languageInstalls++
            return true
        }
    }

    // The delay counts from the dialog's window having focus, which arrives in real time, not on the test clock.
    private fun awaitDialogFocus() {
        compose.mainClock.advanceTimeByFrame()
        onView(isRoot()).inRoot(isDialog()).check(matches(isDisplayed()))
        compose.mainClock.advanceTimeByFrame()
    }

    // Advances to just short of half a second, where the button named [text] is still off, then just past it.
    private fun assertWaitsHalfASecond(text: String) {
        compose.mainClock.advanceTimeBy(448)
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText(text).assertIsNotEnabled()
        compose.mainClock.advanceTimeBy(48)
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText(text).assertIsEnabled()
    }

    private val info = PbwAppInfo(uuid = Uuid.random().toString(), shortName = "Clock", versionLabel = "1.0", resources = Resources())

    @Test
    fun eachStepsConfirmButtonWaitsHalfASecond() {
        val target = Target()
        // Unconfined: the file is offered and its steps prepared before this returns.
        val installer = SideloadInstaller(target, CoroutineScope(Dispatchers.Unconfined), { info }, Dispatchers.Unconfined, { null })
        installer.offerApp { IncomingCopy.Copied(Path("/nonexistent/compose-test.pbw")) }
        compose.mainClock.autoAdvance = false
        compose.setContent { SideloadInstallDialogs(installer) }
        awaitDialogFocus()
        fun step() = (installer.pending.value as? PendingApp)?.step

        compose.onNodeWithText("Next").assertIsNotEnabled()
        assertWaitsHalfASecond("Next")
        compose.onNodeWithText("Next").performClick()
        assertEquals(AppInstallStep.Permissions, step())

        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Install").assertIsNotEnabled()
        assertWaitsHalfASecond("Install")
        compose.onNodeWithText("Install").performClick()
        assertNull(installer.pending.value)
        assertEquals(1, target.sideloads)
    }

    @Test
    fun theReplacedAppsPermanentWatchIdCanBeTurnedOffAndOnInItsStep() {
        val target = Target(InstalledApp("Clock", "0.9"), LockerAppPermissionType.PermanentWatchId)
        val installer = SideloadInstaller(target, CoroutineScope(Dispatchers.Unconfined), { info }, Dispatchers.Unconfined, { null })
        installer.offerApp { IncomingCopy.Copied(Path("/nonexistent/compose-test.pbw")) }
        installer.next(AppInstallStep.Confirm)
        compose.setContent { SideloadInstallDialogs(installer) }
        fun chosen() = (installer.pending.value as PendingApp).permanentWatchId

        compose.onNode(isToggleable()).performScrollTo().assertIsOn().performClick()
        assertEquals(PermissionSetting.FollowGlobal, chosen())
        compose.onNode(isToggleable()).assertIsOff().performClick()
        assertEquals(PermissionSetting.Allow, chosen())
    }

    @Test
    fun theLanguagePacksInstallButtonWaitsHalfASecond() {
        val target = Target()
        val installer = SideloadInstaller(target, CoroutineScope(Dispatchers.Unconfined), { info }, Dispatchers.Unconfined, { null })
        installer.offerLanguagePack("fr.pbl") { IncomingCopy.Copied(Path("/nonexistent/compose-test.pbl")) }
        compose.mainClock.autoAdvance = false
        compose.setContent { SideloadInstallDialogs(installer) }
        awaitDialogFocus()

        compose.onNodeWithText("Install").assertIsNotEnabled()
        assertWaitsHalfASecond("Install")
        compose.onNodeWithText("Install").performClick()
        assertNull(installer.pending.value)
        assertEquals(1, target.languageInstalls)
    }

    private class FakeWindowInfo(focused: Boolean) : WindowInfo {
        override var isWindowFocused by mutableStateOf(focused)
    }

    @Test
    fun theDelayStartsWhenTheWindowHasFocusAndStopsWhenItLosesIt() {
        val window = FakeWindowInfo(focused = false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalWindowInfo provides window) {
                Text(if (armedAfterDelay("key")) "armed" else "waiting")
            }
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText("waiting").assertExists()
        window.isWindowFocused = true
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("waiting").assertExists()
        compose.mainClock.advanceTimeBy(448)
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("waiting").assertExists()
        compose.mainClock.advanceTimeBy(48)
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("armed").assertExists()
        window.isWindowFocused = false
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("waiting").assertExists()
    }

    @Test
    fun theFirmwareQuestionWaitsWhileAnotherFilesStepsAreOpen() {
        val firmware = MutableStateFlow<PendingFirmwareSideload?>(PendingFirmwareSideload(Path("/nonexistent/fw.pbz"), "fw.pbz"))
        val handler = Proxy.newProxyInstance(
            PebbleDeepLinkHandler::class.java.classLoader,
            arrayOf(PebbleDeepLinkHandler::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "getPendingFirmwareSideload" -> firmware
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.get(0)
                "toString" -> "test handler"
                else -> error("${method.name} is not used here")
            }
        } as PebbleDeepLinkHandler
        val installer = SideloadInstaller(Target(), CoroutineScope(Dispatchers.Unconfined), { info }, Dispatchers.Unconfined, { null })
        installer.offerApp { IncomingCopy.Copied(Path("/nonexistent/compose-test.pbw")) }
        compose.setContent { HandedFileDialogs(handler, installer) }
        compose.onNodeWithText("Next").assertExists()
        compose.onNodeWithText("Sideload firmware?").assertDoesNotExist()
        installer.cancel()
        compose.waitForIdle()
        compose.onNodeWithText("Sideload firmware?").assertExists()
    }

    @Test
    fun theFirmwareDialogsInstallWaitsHalfASecond() {
        var installs = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FirmwareSideloadDialog(PendingFirmwareSideload(Path("/nonexistent/fw.pbz"), "fw.pbz"), onInstall = { installs++ }, onCancel = {})
        }
        awaitDialogFocus()
        compose.onNodeWithText("Install").assertIsNotEnabled()
        assertWaitsHalfASecond("Install")
        compose.onNodeWithText("Install").performClick()
        assertEquals(1, installs)
    }
}
