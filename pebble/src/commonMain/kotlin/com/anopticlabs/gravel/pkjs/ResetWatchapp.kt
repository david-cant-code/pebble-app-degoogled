package com.anopticlabs.gravel.pkjs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import coredevices.pebble.rememberLibPebble
import coredevices.ui.PebbleElevatedButton
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlin.uuid.Uuid

private const val BUTTON = "Reset app ID and data"

internal fun resetWatchappText(permanentWatchId: Boolean, leavesDataOnWatch: Boolean): String = listOfNotNull(
    "Deletes what this app saved on your phone and your watch, including its settings and timeline pins, and gives it " +
        "new random IDs, so it starts fresh. Your Internet access and Location choices stay. You can't undo this.",
    "Permanent watch ID is on, so this app's watch ID stays the same. Turn it off if you want that to change too."
        .takeIf { permanentWatchId },
    "This app may keep some of its data on your watch. A reset doesn't delete that part.".takeIf { leavesDataOnWatch },
    "What its developer or a separate companion app already has stays there. With internet on, the developer may still " +
        "recognize you in other ways, such as your IP address.",
    "Gravel sends the app to your watch again, which can take a moment. A watch that isn't connected is cleared the " +
        "next time it connects.",
).joinToString("\n\n")

internal fun resetWatchappMessage(title: String, result: WatchappResetResult): String = when (result) {
    WatchappResetResult.Reset -> "$title was reset"
    WatchappResetResult.NoAppFile -> "Couldn't get or read the file for $title, so nothing was reset"
    WatchappResetResult.Failed -> "Couldn't finish resetting $title. Some of its data may already be deleted. Try again."
}

/** Asks, then resets [app] and gives [say] the outcome, also once the page has closed. A failure stays on the page too. */
@OptIn(DelicateCoroutinesApi::class)
@Composable
fun ResetWatchappButton(
    app: Uuid,
    title: String,
    say: (String) -> Unit,
    modifier: Modifier = Modifier,
    libPebble: LibPebble = rememberLibPebble(),
) {
    if (!libPebble.canReset(app)) return
    val lastResets by libPebble.lastResets.collectAsState()
    val result = lastResets[app]
    val scope = rememberCoroutineScope()
    var question by remember { mutableStateOf<String?>(null) }
    Column(modifier) {
        PebbleElevatedButton(
            text = BUTTON,
            onClick = {
                scope.launch {
                    question = resetWatchappText(
                        permanentWatchId = libPebble.isWatchappPermissionGranted(app, LockerAppPermissionType.PermanentWatchId),
                        leavesDataOnWatch = libPebble.leavesDataOnWatch(app),
                    )
                }
            },
            enabled = app !in lastResets || result != null,
            icon = Icons.Filled.RestartAlt,
            primaryColor = false,
        )
        if (result != null && result != WatchappResetResult.Reset) {
            Text(
                resetWatchappMessage(title, result),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    question?.let { text ->
        AlertDialog(
            onDismissRequest = { question = null },
            title = { Text("Reset $title?") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(text) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        question = null
                        GlobalScope.launch {
                            say("Resetting $title")
                            say(resetWatchappMessage(title, libPebble.resetWatchapp(app)))
                        }
                    },
                ) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { question = null }) { Text("Cancel") } },
        )
    }
}
