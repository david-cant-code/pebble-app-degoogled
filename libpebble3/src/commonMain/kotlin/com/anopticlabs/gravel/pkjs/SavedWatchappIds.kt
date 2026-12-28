package com.anopticlabs.gravel.pkjs

import com.russhwolf.settings.Settings
import io.rebble.libpebblecommon.database.dao.LockerEntryRealDao
import io.rebble.libpebblecommon.database.entity.LockerEntry
import io.rebble.libpebblecommon.js.JsTokenUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.uuid.Uuid

/**
 * Replaces the IDs watchapps saved on the phone and no longer get with the ones they get now (DESIGN_NOTES, "Watchapp
 * IDs"). [savedData] opens a localStorage store by name; an app's is its UUID as its file spells it.
 */
class SavedWatchappIds(
    private val tokens: JsTokenUtil,
    private val knownSerials: suspend () -> List<String>,
    private val savedData: (String) -> Settings,
) {
    @Volatile
    private var sessionStarted = false

    /** For a session of [app] about to start, whose code gets [watchToken] for the watch [serial]. */
    suspend fun updateForSession(app: LockerEntry, declaredUuid: String, serial: String, watchToken: String) {
        sessionStarted = true
        withContext(Dispatchers.IO) { update(app, setOf(declaredUuid), mapOf(serial to watchToken)) }
    }

    /**
     * Replaces the timeline tokens Rebble gave apps in their saved data and deletes them from the locker. Saved data is
     * written to disk in the background, so they are deleted at the first launch that finds none of them saved and
     * where no session, which also replaces them, came first.
     */
    suspend fun dropRebbleTimelineTokens(locker: LockerEntryRealDao) = withContext(Dispatchers.IO) {
        val upToDate = locker.getAllWithUserToken().map { app ->
            val uuid = app.id.toString()
            update(app, setOf(uuid, uuid.uppercase()), emptyMap())
        }
        if (upToDate.all { it } && !sessionStarted) locker.clearUserTokens()
    }

    /** Returns whether the saved data was up to date already. */
    private suspend fun update(app: LockerEntry, storeNames: Set<String>, sessionTokens: Map<String, String>): Boolean {
        val developerId = app.appstoreData?.developerId
        val watchTokens = knownSerials().associateWith { tokens.getWatchToken(app.id, developerId, it) } + sessionTokens
        val replacements = tokens.replacedIds(app, watchTokens) ?: return false
        return (storeNames + settingsPageStoreName(app.id)).map { savedData(it).replaceIds(replacements) }.none { it }
    }
}

/** The name of the store that keeps the localStorage of [app]'s settings page. */
fun settingsPageStoreName(app: Uuid): String = "$app-config"

/**
 * Replaces each key of [replacements] with its value in the names and texts of saved items, and returns whether it
 * changed any. An item already saved under the new name stays, and the one under the old name is removed. Where two
 * old names become one, the item of the earlier key is kept.
 */
internal fun Settings.replaceIds(replacements: Map<String, String>): Boolean {
    var changed = false
    for ((old, new) in replacements) {
        for (name in keys.toList()) {
            val value = getStringOrNull(name) ?: continue
            val newName = name.replace(old, new)
            val newValue = value.replace(old, new)
            if (newName == name && newValue == value) continue
            changed = true
            if (newName == name || !hasKey(newName)) putString(newName, newValue)
            if (newName != name) remove(name)
        }
    }
    return changed
}
