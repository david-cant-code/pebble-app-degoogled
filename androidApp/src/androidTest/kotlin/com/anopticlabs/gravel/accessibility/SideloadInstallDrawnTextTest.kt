package com.anopticlabs.gravel.accessibility

import androidx.compose.ui.test.onNodeWithText
import com.anopticlabs.gravel.install.AppInstallStep
import com.anopticlabs.gravel.install.IncomingCopy
import com.anopticlabs.gravel.install.InstalledApp
import com.anopticlabs.gravel.install.LanguageWatch
import com.anopticlabs.gravel.install.SideloadInstallDialogs
import com.anopticlabs.gravel.install.SideloadInstaller
import com.anopticlabs.gravel.install.SideloadTarget
import com.anopticlabs.gravel.pkjs.PERMANENT_WATCH_ID
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import io.rebble.libpebblecommon.locker.PermissionSetting
import io.rebble.libpebblecommon.metadata.pbw.appinfo.AndroidCompanionAppInstance
import io.rebble.libpebblecommon.metadata.pbw.appinfo.AndroidCompanionAppRoot
import io.rebble.libpebblecommon.metadata.pbw.appinfo.CompanionApp
import io.rebble.libpebblecommon.metadata.pbw.appinfo.PbwAppInfo
import io.rebble.libpebblecommon.metadata.pbw.appinfo.Resources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.io.files.Path
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.uuid.Uuid

/**
 * The install steps for an app file and a language pack another app opens with Gravel, with names as long as real
 * watchapps carry.
 *
 * Run with:
 * adb shell am instrument -w -e class com.anopticlabs.gravel.accessibility.SideloadInstallDrawnTextTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(Parameterized::class)
class SideloadInstallDrawnTextTest(check: DrawnCheck) {

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun checks() = DrawnCheck.entries
    }

    @get:Rule
    val drawn = DrawnText(check)

    private class Target(
        private val replaces: InstalledApp? = null,
        private val classic: Boolean = false,
        private val permanentWatchId: Boolean = false,
    ) : SideloadTarget {
        override suspend fun installedApp(id: Uuid) = replaces
        override suspend fun permissionSetting(id: Uuid, type: LockerAppPermissionType) =
            if (permanentWatchId && type == LockerAppPermissionType.PermanentWatchId) PermissionSetting.Allow else PermissionSetting.Deny
        override fun classicPebbleKitOn() = classic
        override suspend fun sideload(file: Path, permissions: Map<LockerAppPermissionType, PermissionSetting>) = true
        override fun languageWatch() = LanguageWatch("watch", "Pebble Time 2 on the left wrist")
        override fun installLanguagePack(watchId: String, file: Path, name: String) = true
    }

    private val info = PbwAppInfo(
        uuid = Uuid.random().toString(),
        shortName = "Weather",
        longName = "Weather Station Pro with Hourly Forecasts",
        companyName = "Northern Lights Software Collective",
        versionLabel = "12.34",
        resources = Resources(),
        companionApp = CompanionApp(
            AndroidCompanionAppRoot(
                apps = listOf(
                    AndroidCompanionAppInstance("com.northernlights.weatherstation.companion"),
                    AndroidCompanionAppInstance("com.northernlights.weatherstation.companion.legacy"),
                ),
            ),
        ),
    )

    // Unconfined: the file is offered and its steps prepared before this returns.
    private fun installerAt(step: AppInstallStep, target: SideloadTarget, app: PbwAppInfo = info): SideloadInstaller {
        // The file's own checks are stubbed to pass: the file does not exist.
        val installer = SideloadInstaller(target, CoroutineScope(Dispatchers.Unconfined), { app }, Dispatchers.Unconfined, { null })
        installer.offerApp { IncomingCopy.Copied(Path("/nonexistent/drawn-text-test.pbw")) }
        AppInstallStep.entries.take(step.ordinal).forEach { installer.next(it) }
        return installer
    }

    @Test
    fun newApp() {
        val installer = installerAt(AppInstallStep.Confirm, Target())
        drawn.setContent { SideloadInstallDialogs(installer) }
        drawn.assertReadable()
    }

    @Test
    fun replacement() {
        val installer = installerAt(AppInstallStep.Confirm, Target(InstalledApp("Weather Station Pro (older build)", "11.0")))
        drawn.setContent { SideloadInstallDialogs(installer) }
        drawn.assertReadable()
    }

    @Test
    fun permissions() {
        val installer = installerAt(AppInstallStep.Permissions, Target(InstalledApp("Weather Station Pro", "11.0")))
        drawn.setContent { SideloadInstallDialogs(installer) }
        drawn.assertReadable()
    }

    @Test
    fun permissionsOfAnAppWithItsPermanentWatchIdOn() {
        val target = Target(InstalledApp("Weather Station Pro", "11.0"), permanentWatchId = true)
        val installer = installerAt(AppInstallStep.Permissions, target)
        drawn.setContent { SideloadInstallDialogs(installer) }
        drawn.compose.onNodeWithText(PERMANENT_WATCH_ID).assertExists()
        drawn.assertReadable()
    }

    @Test
    fun companionsWithClassicOn() {
        val installer = installerAt(AppInstallStep.Companions, Target(classic = true))
        drawn.setContent { SideloadInstallDialogs(installer) }
        drawn.assertReadable()
    }

    @Test
    fun classicOnWithoutCompanions() {
        val installer = installerAt(AppInstallStep.Companions, Target(classic = true), info.copy(companionApp = null))
        drawn.setContent { SideloadInstallDialogs(installer) }
        drawn.assertReadable()
    }

    @Test
    fun languagePack() {
        val installer = SideloadInstaller(Target(), CoroutineScope(Dispatchers.Unconfined), ioDispatcher = Dispatchers.Unconfined)
        installer.offerLanguagePack("pebble-language-francais-canadien.pbl") {
            IncomingCopy.Copied(Path("/nonexistent/drawn-text-test.pbl"))
        }
        drawn.setContent { SideloadInstallDialogs(installer) }
        drawn.assertReadable()
    }
}
