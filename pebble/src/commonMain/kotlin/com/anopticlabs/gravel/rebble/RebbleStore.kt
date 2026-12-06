package com.anopticlabs.gravel.rebble

import androidx.room.RoomDatabase
import androidx.sqlite.SQLiteConnection
import co.touchlab.kermit.Logger
import com.anopticlabs.gravel.locker.isOnGoogleStorage
import com.anopticlabs.gravel.locker.matchableHost
import com.russhwolf.settings.Settings
import coredevices.database.AppstoreSource
import coredevices.database.AppstoreSourceDao
import coredevices.database.HEARTED_COLLECTION_SLUG
import coredevices.pebble.services.REBBLE_FEED_URL
import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.parseUrl
import kotlinx.io.IOException

private val logger = Logger.withTag("RebbleStore")

/** Only the built-in row carries search keys (`AppstoreSettingsScreenViewModel.addSource` stores none). */
fun AppstoreSource.isBuiltInRebbleStore(): Boolean = url == REBBLE_FEED_URL && algoliaAppId != null

/** The Google acknowledgement turning on the built-in Rebble App Store asks for; kept when the store is turned off. */
class RebbleStoreAcknowledgement(private val settings: Settings) {
    val isRecorded: Boolean get() = settings.getBoolean(KEY, false)

    fun record() = settings.putBoolean(KEY, true)

    private companion object {
        const val KEY = "rebble_store_google_acknowledged"
    }
}

/** The built-in Rebble App Store is on with its row enabled and the acknowledgement on record. */
class RebbleStoreSwitch(private val sources: AppstoreSourceDao, private val acknowledgement: RebbleStoreAcknowledgement) {
    suspend fun isOn(): Boolean =
        acknowledgement.isRecorded && sources.getAllEnabledSources().any { it.isBuiltInRebbleStore() }
}

/** Whether [url] is on Rebble's servers (a rebble.io host) or Google's storage. */
fun isRebbleHosted(url: String): Boolean {
    val host = matchableHost(parseUrl(url)?.host ?: return false) ?: return true
    return host == "rebble.io" || host.endsWith(".rebble.io") || isOnGoogleStorage(url)
}

class RebbleStoreOffException : IOException("The Rebble App Store is turned off")

/** For the built-in Rebble App Store's client: its requests are refused while the store is off. */
fun refuseWhileRebbleStoreOff(switch: RebbleStoreSwitch): ClientPlugin<Unit> =
    createClientPlugin("RefuseWhileRebbleStoreOff") {
        onRequest { _, _ -> if (!switch.isOn()) throw RebbleStoreOffException() }
    }

/**
 * While no acknowledgement is on record, each time the app opens `CoreDatabase`: the built-in Rebble App Store off, its
 * hearts and Hearted collections deleted (earlier versions turned it on with Rebble sign-in and filled them from it).
 */
class ResetBuiltInRebbleStore(private val acknowledgement: RebbleStoreAcknowledgement) : RoomDatabase.Callback() {
    // Runs inside the first open, under the lock later opens wait on, before any query (room-runtime-android 2.8.4:
    // BaseRoomConnectionManager.onOpen and DriverWrapper.openLocked).
    override fun onOpen(connection: SQLiteConnection) {
        try {
            if (acknowledgement.isRecorded) return
            val changed = RESET.sumOf { (sql, args) ->
                connection.prepare(sql).use { statement ->
                    args.forEachIndexed { i, arg -> statement.bindText(i + 1, arg) }
                    statement.step()
                }
                connection.prepare("SELECT changes()").use {
                    it.step()
                    it.getLong(0)
                }
            }
            if (changed > 0) logger.i { "Reset the built-in Rebble App Store ($changed rows)" }
        } catch (e: Exception) {
            // The database still opens; the next time the app's process starts, this runs again.
            logger.e(e) { "Could not reset the built-in Rebble App Store" }
        }
    }

    private companion object {
        const val BUILT_IN = "SELECT id FROM AppstoreSource WHERE url = ? AND algoliaAppId IS NOT NULL"
        val RESET = listOf(
            "UPDATE AppstoreSource SET enabled = 0 WHERE enabled = 1 AND id IN ($BUILT_IN)" to listOf(REBBLE_FEED_URL),
            "DELETE FROM HeartEntity WHERE sourceId IN ($BUILT_IN)" to listOf(REBBLE_FEED_URL),
            "DELETE FROM AppstoreCollection WHERE synthetic = 1 AND slug = ? AND sourceId IN ($BUILT_IN)" to
                listOf(HEARTED_COLLECTION_SLUG, REBBLE_FEED_URL),
        )
    }
}
