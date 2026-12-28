package com.anopticlabs.gravel.install

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.anopticlabs.gravel.pkjs.PERMANENT_WATCH_ID
import com.anopticlabs.gravel.pkjs.permanentWatchIdSetting
import coredevices.pebble.PebbleDeepLinkHandler
import coredevices.pebble.PendingFirmwareSideload
import coredevices.pebble.rememberLibPebble
import coredevices.pebble.ui.DescribedToggle
import coredevices.pebble.ui.FirmwareSideloadDialog
import coredevices.pebble.ui.PermissionChoices
import coredevices.pebble.ui.permissionOptions
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import io.rebble.libpebblecommon.locker.PermissionSetting
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import kotlin.time.Duration.Companion.milliseconds

/** The install steps [SideloadInstaller] holds, as dialogs over the watch home screen. */
@Composable
fun SideloadInstallDialogs(installer: SideloadInstaller = koinInject()) {
    val pending by installer.pending.collectAsState()
    when (val install = pending) {
        is PendingApp -> AppInstallDialog(install, installer)
        is PendingLanguagePack -> LanguagePackDialog(install, installer)
        null -> Unit
    }
}

/** How long a confirm button ignores taps after its dialog shows or comes back to the front. */
private val CONFIRM_DELAY = 500.milliseconds

/**
 * Whether a confirm button for [key] takes taps: from [CONFIRM_DELAY] after its window has focus, until the window
 * loses it. Call it inside the dialog's own content, so the window is the dialog's.
 */
@Composable
fun armedAfterDelay(key: Any): Boolean {
    val focused = LocalWindowInfo.current.isWindowFocused
    var armed by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key, focused) {
        armed = false
        if (focused) {
            delay(CONFIRM_DELAY)
            armed = true
        }
    }
    return armed && focused
}

/** The waiting firmware file to ask about, which waits while an app's or language pack's steps are open. */
internal fun firmwareDialogToShow(firmware: PendingFirmwareSideload?, install: PendingInstall?): PendingFirmwareSideload? =
    firmware?.takeIf { install == null }

/** The firmware question and the install steps for files Gravel was handed, as [firmwareDialogToShow] orders them. */
@Composable
fun HandedFileDialogs(deepLinkHandler: PebbleDeepLinkHandler, installer: SideloadInstaller) {
    val firmware by deepLinkHandler.pendingFirmwareSideload.collectAsState()
    val install by installer.pending.collectAsState()
    firmwareDialogToShow(firmware, install)?.let { pending ->
        FirmwareSideloadDialog(
            pending,
            onInstall = { deepLinkHandler.confirmPendingFirmwareSideload(pending) },
            onCancel = { deepLinkHandler.dismissPendingFirmwareSideload(pending) },
        )
    }
    SideloadInstallDialogs(installer)
}

@Composable
private fun AppInstallDialog(app: PendingApp, installer: SideloadInstaller) {
    AlertDialog(
        onDismissRequest = installer::cancel,
        title = { Text(appStepTitle(app)) },
        text = {
            key(app.step) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when (app.step) {
                        AppInstallStep.Confirm -> Text(confirmStepText(app))
                        AppInstallStep.Permissions -> PermissionsStep(app, installer)
                        AppInstallStep.Companions -> Text(companionStepText(app))
                    }
                }
            }
        },
        confirmButton = {
            val armed = armedAfterDelay(app.file to app.step)
            TextButton(onClick = { installer.next(app.step) }, enabled = armed) { Text(appStepConfirmLabel(app)) }
        },
        dismissButton = { TextButton(onClick = installer::cancel) { Text("Cancel") } },
    )
}

@Composable
private fun PermissionsStep(app: PendingApp, installer: SideloadInstaller) {
    Text(permissionStepText(app))
    Spacer(Modifier.height(12.dp))
    PermissionStepChoice("Internet access", LockerAppPermissionType.Network, app.network, installer)
    Spacer(Modifier.height(12.dp))
    PermissionStepChoice("Location", LockerAppPermissionType.Location, app.location, installer)
    app.permanentWatchId?.let { setting ->
        Spacer(Modifier.height(8.dp))
        DescribedToggle(PERMANENT_WATCH_ID, REPLACED_APP_HAS_PERMANENT_WATCH_ID, setting == PermissionSetting.Allow) { on ->
            installer.setPermission(LockerAppPermissionType.PermanentWatchId, permanentWatchIdSetting(on))
        }
    }
}

@Composable
private fun PermissionStepChoice(
    label: String,
    type: LockerAppPermissionType,
    setting: PermissionSetting,
    installer: SideloadInstaller,
) {
    val globalAllowed by rememberLibPebble().globalDefault(type).collectAsState(false)
    val options = permissionOptions(globalAllowed)
    Text(label, style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(4.dp))
    PermissionChoices(options.map { it.second }, options.indexOfFirst { it.first == setting }) { index ->
        installer.setPermission(type, options[index].first)
    }
}

@Composable
private fun LanguagePackDialog(pack: PendingLanguagePack, installer: SideloadInstaller) {
    AlertDialog(
        onDismissRequest = installer::cancel,
        title = { Text("Install this language pack?") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(languagePackText(pack)) } },
        confirmButton = {
            TextButton(onClick = installer::installLanguagePack, enabled = armedAfterDelay(pack)) { Text("Install") }
        },
        dismissButton = { TextButton(onClick = installer::cancel) { Text("Cancel") } },
    )
}

private const val REPLACED_APP_HAS_PERMANENT_WATCH_ID =
    "On for the app this file replaces. With this on, the app gets an ID made from your watch's serial number."

private const val SETTINGS_PATH = "Settings > Apps > Watch App Permissions"

/** Most companion apps step 3 lists by name. */
const val MAX_COMPANIONS_LISTED = 10

internal fun appStepTitle(app: PendingApp): String = when (app.step) {
    AppInstallStep.Confirm -> when {
        app.replaces != null -> "Replace an app you have?"
        app.watchface -> "Install this watchface?"
        else -> "Install this app?"
    }
    AppInstallStep.Permissions -> "Access for this app"
    AppInstallStep.Companions -> if (app.usesPebbleKit2) "Companion apps" else "Apps on your phone"
}

// Values from the file go on labeled lines of their own.
private fun PendingApp.labeledLines(): String = buildString {
    append("Name: $title")
    if (version.isNotEmpty()) append("\nVersion: $version")
    if (developer.isNotEmpty()) append("\nDeveloper: $developer")
}

internal fun confirmStepText(app: PendingApp): String {
    val installed = app.replaces
        ?: return app.labeledLines() + "\n\nGravel can't check where this file came from or who made it. Only install " +
            "files from sources you trust."
    val installedVersion = installed.version?.takeIf { it.isNotEmpty() }?.let { " (version $it)" }.orEmpty()
    return "Installing this file replaces an app on your phone and watch.\n\nReplaces: ${installed.title}" +
        "$installedVersion\n${app.labeledLines()}\n\nGravel can't check who made the file. Only replace an app with " +
        "a file from a source you trust."
}

internal fun permissionStepText(app: PendingApp): String {
    val start = if (app.replaces != null) "They start at what the app it replaces has now." else "They start at your defaults."
    return "If this app runs code inside Gravel (some watchfaces and apps do, to fetch things like weather), these " +
        "control what that code can reach. $start You can change them later on the app's page."
}

internal fun companionStepText(app: PendingApp): String {
    if (!app.usesPebbleKit2) {
        return "Classic PebbleKit is on ($SETTINGS_PATH). While it's on, any app on your phone can receive what this " +
            "app sends from the watch, send messages to it, and start or stop it."
    }
    return buildString {
        append("This file names these apps on your phone as its companions:\n")
        app.companions.take(MAX_COMPANIONS_LISTED).forEach { append("\n\u2022 ${breakable(it)}") }
        if (app.companions.size > MAX_COMPANIONS_LISTED) append("\nand ${app.companions.size - MAX_COMPANIONS_LISTED} more")
        append(
            "\n\nWhile PebbleKit 2 is on ($SETTINGS_PATH), a named app installed on this phone can exchange data " +
                "with this app, start and stop it, and add and remove its timeline pins. It can also see which " +
                "watchface or app is running on your watch, and the watch model and firmware. Gravel trusts every " +
                "app this file names. To block all of them, turn PebbleKit 2 off.",
        )
        if (app.classicPebbleKitOn) {
            append("\n\nClassic PebbleKit is also on, so any app on your phone can start or stop this app.")
        }
    }
}

internal fun appStepConfirmLabel(app: PendingApp): String = when (app.step) {
    AppInstallStep.Confirm -> "Next"
    AppInstallStep.Permissions -> if (app.hasCompanionStep) "Next" else "Install"
    AppInstallStep.Companions -> "I understand"
}

internal fun languagePackText(pack: PendingLanguagePack): String =
    "File: ${breakable(pack.shownName)}\nWatch: ${pack.watch.name}\n\nGravel can't check who made the file. Only " +
        "install language packs from sources you trust."

/** [name] with a line break allowed after each dot, underscore and hyphen, so a long package or file name wraps there. */
private fun breakable(name: String): String =
    name.replace(".", ".\u200B").replace("_", "_\u200B").replace("-", "-\u200B")
