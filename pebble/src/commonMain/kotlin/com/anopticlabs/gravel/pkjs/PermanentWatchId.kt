package com.anopticlabs.gravel.pkjs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import coredevices.pebble.ui.DescribedToggle
import io.rebble.libpebblecommon.locker.PermissionSetting

const val PERMANENT_WATCH_ID = "Permanent watch ID"

private const val DESCRIPTION =
    "When this app asks for an ID for your watch, Gravel gives it a random one that no other app gets. With this on, " +
        "the app gets your watch's permanent ID instead, the one the official Pebble app gives it. That might help if " +
        "the app stopped recognizing your watch or lost settings kept on its developer's servers, or it might change " +
        "nothing. The permanent ID is made from your watch's serial number, which never changes, so this weakens your " +
        "privacy. Takes effect by the next time the app starts on your watch. Off by default."

private const val CONFIRM_TITLE = "Use your permanent watch ID?"

private const val CONFIRM_TEXT =
    "This weakens your privacy.\n\n" +
        "The permanent ID is made from your watch's serial number, and someone who has the ID can likely work out the " +
        "serial number from it. It stays the same if you reinstall Gravel, change phones or factory reset your " +
        "watch.\n\n" +
        "The developer can use it to recognize your watch in any of their apps that gets it, and to match it with " +
        "anything they stored when one of their apps had it before.\n\n" +
        "It might bring back features that stopped working, or it might change nothing. If you turn it off later, the " +
        "app gets its random ID again, but the app and its developer can keep the permanent one."

/** The switch's stored setting: off is no row, which the resolver reads as off for every app. */
fun permanentWatchIdSetting(on: Boolean): PermissionSetting =
    if (on) PermissionSetting.Allow else PermissionSetting.FollowGlobal

/** An app page's permanent watch ID switch. Turning it on asks first; turning it off does not. */
@Composable
fun PermanentWatchIdSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    DescribedToggle(PERMANENT_WATCH_ID, DESCRIPTION, on) { turnOn ->
        if (turnOn) confirming = true else onChange(false)
    }
    if (!confirming) return
    AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(CONFIRM_TITLE) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(CONFIRM_TEXT) } },
        confirmButton = {
            TextButton(
                onClick = {
                    confirming = false
                    onChange(true)
                },
            ) { Text("Turn on") }
        },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
    )
}
