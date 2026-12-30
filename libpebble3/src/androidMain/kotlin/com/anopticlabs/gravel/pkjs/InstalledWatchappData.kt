package com.anopticlabs.gravel.pkjs

import android.content.Context
import co.touchlab.kermit.Logger
import io.rebble.libpebblecommon.js.jsSettingsPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import kotlin.uuid.Uuid

class InstalledWatchappData(private val context: Context) : SavedWatchappData {
    override suspend fun delete(stores: Set<String>): Boolean {
        WatchappBrowserData.awaitEndedPages()
        // A session's last save can still be on its way to the disk; commit() returns after it (android16-release,
        // SharedPreferencesImpl.java, enqueueDiskWrite).
        return withContext(Dispatchers.IO) {
            stores.map { jsSettingsPreferences(context, it).edit().clear().commit() }.all { it }
        }
    }
}

/** [WatchesToClearStore] in [file], backed up with the app's files. A file that cannot be read counts as empty. */
class WatchesToClearFile internal constructor(private val file: File) : WatchesToClearStore {
    constructor(context: Context) : this(File(context.filesDir, "watchapp_watches_to_clear"))

    override fun load(): Map<Uuid, Set<String>> = try {
        if (file.exists()) {
            Json.decodeFromString<Map<String, Set<String>>>(file.readText()).mapKeys { (app, _) -> Uuid.parse(app) }
        } else {
            emptyMap()
        }
    } catch (e: IOException) {
        unreadable(e)
    } catch (e: IllegalArgumentException) {
        unreadable(e)
    }

    private fun unreadable(e: Exception): Map<Uuid, Set<String>> {
        logger.e { "Could not read which watches to clear (${e::class.simpleName})" }
        return emptyMap()
    }

    override suspend fun save(watches: Map<Uuid, Set<String>>) = withContext(Dispatchers.IO) {
        writeDurably(file, Json.encodeToString(watches.mapKeys { (app, _) -> "$app" }).encodeToByteArray())
    }

    private companion object {
        val logger = Logger.withTag("WatchesToClearFile")
    }
}
