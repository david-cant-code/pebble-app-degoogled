package com.anopticlabs.gravel.pkjs

import co.touchlab.kermit.Logger
import io.rebble.libpebblecommon.database.dao.LockerEntryRealDao
import io.rebble.libpebblecommon.database.dao.TimelinePinRealDao
import io.rebble.libpebblecommon.database.dao.TimelineReminderRealDao
import io.rebble.libpebblecommon.database.entity.LockerEntry
import io.rebble.libpebblecommon.di.LibPebbleCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.uuid.Uuid

enum class WatchappResetResult {
    Reset,

    /** Nothing was reset: the app is gone, or the phone could not get its file, which each watch needs again. */
    NoAppFile,

    /** The app may have lost its saved data, and has its old IDs or new ones; the reset can be repeated. */
    Failed,
}

interface WatchappResets {
    /** The last reset of each app since Gravel started: its result, or null while it runs. */
    val lastResets: StateFlow<Map<Uuid, WatchappResetResult?>>

    /** False for the app whose data the embedding app keeps itself (WatchAppCaptures). */
    fun canReset(app: Uuid): Boolean

    /**
     * Deletes what the watchapp [app] saved and gives it new IDs (DESIGN_NOTES, "Watchapp IDs"). It does not wait for
     * the watches: each is cleared while it is connected.
     */
    suspend fun resetWatchapp(app: Uuid): WatchappResetResult

    /**
     * Whether [app] is known to run JavaScript on the watch. The localStorage of such an app is a file of its own there
     * (coredevices/moddable f088f35c8, storage-pebble.c, xs_directorystorage_open), and a removal deletes another
     * (PebbleOS v4.48.4, persist/service.c, persist_service_delete_file).
     */
    suspend fun leavesDataOnWatch(app: Uuid): Boolean
}

/** The stores that hold watchapps' localStorage, named as [settingsPageStoreName] and WebViewJsRunner name them. */
fun interface SavedWatchappData {
    /** Returns whether all of [stores] are empty on the disk. Call while no session of the app runs. */
    suspend fun delete(stores: Set<String>): Boolean
}

/** [declaredUuid] gives the app's UUID as its file spells it, getting the file if the phone does not have it. */
class WatchappReset(
    private val locker: LockerEntryRealDao,
    private val pins: TimelinePinRealDao,
    private val reminders: TimelineReminderRealDao,
    private val ids: WatchappIds,
    private val savedData: SavedWatchappData,
    private val gate: WatchappSessionGate,
    private val scope: LibPebbleCoroutineScope,
    private val knownWatches: suspend () -> Set<String>,
    private val declaredUuid: suspend (LockerEntry) -> String,
    private val flags: WatchappFlags,
    private val captureApp: Uuid?,
) : WatchappResets {
    private val oneAtATime = Mutex()
    override val lastResets = MutableStateFlow<Map<Uuid, WatchappResetResult?>>(emptyMap())

    override fun canReset(app: Uuid): Boolean = app != captureApp

    // In the library's scope, so a caller that goes away does not leave a reset half done.
    override suspend fun resetWatchapp(app: Uuid): WatchappResetResult {
        lastResets.update { it + (app to null) }
        return scope.async {
            oneAtATime.withLock { reset(app) }.also { result -> lastResets.update { it + (app to result) } }
        }.await()
    }

    override suspend fun leavesDataOnWatch(app: Uuid): Boolean =
        locker.getEntry(app)?.let { flags.has(WatchappFlag.JavaScriptOnWatch, it) } ?: false

    private suspend fun reset(app: Uuid): WatchappResetResult {
        val declared = try {
            val entry = locker.getEntry(app)?.takeUnless { it.systemApp } ?: return WatchappResetResult.NoAppFile
            declaredUuid(entry)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.w { "Not resetting $app: no file for it (${e::class.simpleName})" }
            return WatchappResetResult.NoAppFile
        }
        // A file can name another app, whose data stays.
        val spellings = setOf("$app", "$app".uppercase(), declared).filter { Uuid.parseOrNull(it) == app }
        val stores = spellings.toSet() + settingsPageStoreName(app)
        return try {
            gate.withoutSessions(app) { if (startOver(app, stores)) WatchappResetResult.Reset else WatchappResetResult.Failed }
                ?: WatchappResetResult.Failed.also { logger.w { "Not resetting $app: its session did not stop" } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.e { "Could not reset $app (${e::class.simpleName})" }
            WatchappResetResult.Failed
        }
    }

    // The new IDs come last: a reset that stops earlier can be repeated, and never leaves old data beside a new ID.
    private suspend fun startOver(app: Uuid, stores: Set<String>): Boolean {
        if (!savedData.delete(stores)) return false
        pins.markAllForDeletionByParentIdsWithReminders(listOf(app), reminders)
        gate.requireClear(app, knownWatches())
        return ids.renew(app)
    }

    private companion object {
        val logger = Logger.withTag("WatchappReset")
    }
}
