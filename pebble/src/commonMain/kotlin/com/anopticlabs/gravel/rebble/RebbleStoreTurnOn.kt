package com.anopticlabs.gravel.rebble

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import coredevices.database.AppstoreSource
import coredevices.database.AppstoreSourceDao

fun AppstoreSource.asksBeforeTurningOn(): Boolean = isBuiltInRebbleStore() && !enabled

/** For Configure Appstore Sources' tick: true when turning [sourceId] on shows [RebbleStoreTurnOnDialog] first. */
fun List<AppstoreSource>.asksBeforeTurningOn(sourceId: Int, isEnabled: Boolean): Boolean =
    isEnabled && firstOrNull { it.id == sourceId }?.asksBeforeTurningOn() == true

/** The acknowledgement goes on record before the store turns on. */
suspend fun turnOnAfterAcknowledgement(acknowledgement: RebbleStoreAcknowledgement, sources: AppstoreSourceDao, sourceId: Int) {
    acknowledgement.record()
    sources.setSourceEnabled(sourceId, true)
}

const val REBBLE_STORE_TURN_ON_TITLE = "Turn on the Rebble App Store?"
const val REBBLE_STORE_TURN_ON_TEXT = "The Rebble App Store runs on Google Cloud. Its pages and images come from " +
    "Rebble's servers there, and its app files download straight from Google's storage, so each download gives " +
    "Google your IP address and which app it is. Gravel downloads an app when you install it, and may download it " +
    "again later if the copy on your phone is gone."

@Composable
fun RebbleStoreTurnOnDialog(onTurnOn: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(REBBLE_STORE_TURN_ON_TITLE) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(REBBLE_STORE_TURN_ON_TEXT) } },
        confirmButton = { TextButton(onClick = onTurnOn) { Text("Turn on") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
