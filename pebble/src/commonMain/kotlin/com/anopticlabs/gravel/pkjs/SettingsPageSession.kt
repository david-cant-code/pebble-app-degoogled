package com.anopticlabs.gravel.pkjs

import io.rebble.libpebblecommon.connection.CompanionApp
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.PebbleDevice
import io.rebble.libpebblecommon.connection.PebbleDevices
import io.rebble.libpebblecommon.js.PKJSApp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlin.uuid.Uuid

/**
 * The PebbleKit JS session a settings page belongs to, whose saved settings it shows and which gets
 * its result: [app]'s on the connected watch, null while [app] has none there.
 */
internal class SettingsPageSession(
    private val watches: PebbleDevices,
    private val watchIdentifier: String,
    private val app: Uuid?,
) {
    val current: PKJSApp? get() = companions(watches.value).value.pageSession()

    @OptIn(ExperimentalCoroutinesApi::class)
    val changes: Flow<PKJSApp?> = watches.flatMapLatest(::companions).map { it.pageSession() }

    private fun companions(devices: List<PebbleDevice>): StateFlow<List<CompanionApp>> =
        devices.filterIsInstance<ConnectedPebbleDevice>().firstOrNull { it.identifier.asString == watchIdentifier }
            ?.currentCompanionAppSessions ?: MutableStateFlow(emptyList())

    private fun List<CompanionApp>.pageSession() = filterIsInstance<PKJSApp>().firstOrNull { it.uuid == app }
}
