package com.anopticlabs.gravel.pkjs

import co.touchlab.kermit.Logger
import coredev.BlobDatabase
import io.rebble.libpebblecommon.SystemAppIDs.TICTOC_APP_UUID
import io.rebble.libpebblecommon.connection.PebbleIdentifier
import io.rebble.libpebblecommon.connection.endpointmanager.AppOrderManager
import io.rebble.libpebblecommon.connection.endpointmanager.blobdb.BlobDB
import io.rebble.libpebblecommon.database.dao.KnownWatchDao
import io.rebble.libpebblecommon.database.dao.LockerEntryRealDao
import io.rebble.libpebblecommon.database.dao.TimelinePinRealDao
import io.rebble.libpebblecommon.database.entity.LockerEntry
import io.rebble.libpebblecommon.database.entity.LockerEntrySyncEntity
import io.rebble.libpebblecommon.database.entity.asMetadata
import io.rebble.libpebblecommon.di.ConnectionCoroutineScope
import io.rebble.libpebblecommon.locker.AppType
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.packets.blobdb.AppMetadata
import io.rebble.libpebblecommon.packets.blobdb.BlobCommand
import io.rebble.libpebblecommon.packets.blobdb.BlobResponse.BlobStatus
import io.rebble.libpebblecommon.services.app.AppRunStateService
import io.rebble.libpebblecommon.services.appmessage.AppMessageService
import io.rebble.libpebblecommon.structmapper.SUUID
import io.rebble.libpebblecommon.structmapper.StructMapper
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/**
 * Clears what reset apps saved on one connected watch, by removing each and adding it back. The watch deletes an app's
 * storage when the app is removed, not when it is replaced (PebbleOS v4.48.4, app_install_manager.c,
 * app_install_launcher_task_callback). Its answer does not say that this is done, and it skips it while it works on an
 * earlier change of its apps (app_install_do_callbacks), so a removal waits for [BlobDB.withAppsQuiet].
 */
class WatchappWatchClearer(
    identifier: PebbleIdentifier,
    private val gate: WatchappSessionGate,
    private val blobDb: BlobDB,
    private val locker: LockerEntryRealDao,
    private val pins: TimelinePinRealDao,
    private val knownWatches: KnownWatchDao,
    private val appRunState: AppRunStateService,
    private val appMessages: AppMessageService,
    private val appOrder: AppOrderManager,
    private val flags: WatchappFlags,
    private val scope: ConnectionCoroutineScope,
) {
    private val watch = identifier.asString

    /** Call before a session of any app may start on this watch: it can be noted under its other Bluetooth address. */
    suspend fun init(watchType: WatchType, serial: String) {
        val sameSerial = knownWatches.knownWatches().filter { serial.isNotBlank() && it.serial == serial }
        gate.sameWatch(watch, sameSerial.map { it.transportIdentifier }.toSet() - watch)
        scope.launch { gate.storeUnstored() }
        (gate.closedFaces(watch) - gate.appsToClear(watch).first()).forEach { scope.launch { startAgain(it) } }
        scope.launch {
            while (true) {
                val failed = gate.appsToClear(watch).first { it.isNotEmpty() }.filterNot { clear(it, watchType) }
                if (failed.isNotEmpty()) withTimeoutOrNull(RETRY_DELAY) { gate.appsToClear(watch).first { !failed.containsAll(it) } }
            }
        }
    }

    /** Returns false when it failed. The app stays noted until the watch has it back, also for the next connection. */
    private suspend fun clear(app: Uuid, watchType: WatchType): Boolean = blobDb.withAppsQuiet {
        val entry = locker.getEntry(app)
        val wasOpen = appRunState.runningApp.value == app
        if (wasOpen) {
            if (entry?.type == AppType.Watchface.code) gate.noteClosedFace(app, watch)
            stop(app)
        }
        when (val answer = delete(BlobDatabase.App, app)) {
            BlobStatus.Success -> Unit
            // The watch can have lost the app and kept its storage. It gets an entry for it, for the next removal.
            BlobStatus.KeyDoesNotExist ->
                return@withAppsQuiet insert(AppMetadata(uuid = app, flags = HIDDEN, appName = entry?.title ?: "Removed app"), app)
            else -> {
                logger.w { "$watch did not remove $app: $answer" }
                return@withAppsQuiet false
            }
        }
        // The watch does not report the end of a background worker.
        val hasWorker = entry != null && flags.has(WatchappFlag.HasWorker, entry)
        // The app can have started again before the removal, which then closes it. That start can be reported late.
        do {
            if (withTimeoutOrNull(BlobDB.APPS_QUIET_TIME) { appRunState.runningApp.first { it != app }; true } == null) {
                // A report can have been lost: ask, for the next try.
                appRunState.waitForInitialAppRunState()
                return@withAppsQuiet false
            }
            delay(if (hasWorker) BlobDB.APPS_QUIET_TIME else SETTLE_TIME)
        } while (appRunState.runningApp.value == app)
        // A removal leaves the app's text in the launcher (app_glance_service.c, prv_handle_app_cache_event). Any answer
        // will do, such as that the watch has no such database.
        delete(BlobDatabase.AppGlance, app) ?: return@withAppsQuiet false
        pins.forgetPinsOnWatch(app, watch)
        appMessages.dropUnread(app)
        if (!addBack(app, watchType)) return@withAppsQuiet false
        appOrder.forgetSentOrder()
        gate.cleared(app, watch)
        scope.launch {
            startAgain(app, wasOpen)
            appOrder.resendOrder()
        }
        true
    }

    /**
     * Closes [app] alone. A removal would close it and its worker together, which can take the watch any time
     * (process_manager.c, process_manager_process_cleanup).
     */
    private suspend fun stop(app: Uuid) {
        appRunState.stopApp(app)
        withTimeoutOrNull(BlobDB.APPS_QUIET_TIME) { appRunState.runningApp.first { it != null && it != app } }
    }

    private suspend fun delete(database: BlobDatabase, app: Uuid): BlobStatus? =
        blobDb.sendAppCommand { BlobCommand.DeleteCommand(it, database, key(app)) }

    private suspend fun insert(metadata: AppMetadata, app: Uuid): Boolean =
        blobDb.sendAppCommand { BlobCommand.InsertCommand(it, BlobDatabase.App, key(app), metadata.toBytes()) } == BlobStatus.Success

    private fun key(app: Uuid) = SUUID(StructMapper(), app).toBytes()

    /** Returns false when the watch did not take the app. One that does not belong on this watch stays off it. */
    private suspend fun addBack(app: Uuid, watchType: WatchType): Boolean {
        // The locker sync can leave an app whose first try failed to the next connection.
        val due = locker.dirtyRecordsForWatchInsert(watch, timestampMs = 0, insertOnlyAfterMs = -1).first().find { it.record.id == app }
        val leaves = locker.dirtyRecordsForWatchDelete(watch, timestampMs = 0).first().any { it.record.id == app }
        val entry = due?.record ?: locker.getEntry(app)?.takeIf { !leaves && locker.existsOnWatch(watch, app).first() }
        val metadata = entry?.asMetadata(watchType)
        if (metadata == null) {
            locker.markDeletedFromWatch(LockerEntrySyncEntity(app, watch, watchSynchHashcode = 0))
            return true
        }
        if (!insert(metadata, app)) return false
        if (due != null) locker.markSyncedToWatch(LockerEntrySyncEntity(app, watch, due.recordHashcode))
        return true
    }

    /**
     * Starts [app] if the watch shows its launcher or TicToc, a watchapp over any watchface too. The watch forgets a
     * chosen watchface it does not have (shell/normal/prefs.c, watchface_get_default_install_id), so a watchface is
     * started again at the next connection too if this one ends first.
     */
    private suspend fun startAgain(app: Uuid, wasOpen: Boolean = false) {
        val closedFace = app in gate.closedFaces(watch)
        if (!wasOpen && !closedFace) return
        withTimeoutOrNull(LAUNCH_TIMEOUT) {
            val shown = awaitLoaded(app)
            val nothingOpened = shown == LAUNCHER || shown == TICTOC_APP_UUID ||
                (!closedFace && locker.getEntry(shown)?.type == AppType.Watchface.code)
            if (nothingOpened && locker.existsOnWatch(watch, app).first()) {
                start(app)
                appRunState.runningApp.first { it != null && it != shown }
                awaitLoaded(app)
            }
        }
        gate.forgetClosedFace(app, watch)
    }

    /**
     * Returns what the watch shows once that is not the loading screen, and starts [app] while it stays: it can miss the
     * end of a loading, or show that one failed (apps/system/app_fetch_ui.c, prv_app_fetch_event_handler).
     */
    private suspend fun awaitLoaded(app: Uuid): Uuid {
        while (true) {
            withTimeoutOrNull(LOAD_TIME) { appRunState.runningApp.first { it != null && it != APP_FETCH } }?.let { return it }
            if (appRunState.runningApp.value == APP_FETCH) start(app)
        }
    }

    // launchApp also waits until the app runs, which can take a loading.
    private suspend fun start(app: Uuid) = withTimeoutOrNull(START_TIME) { appRunState.launchApp(app) }

    private companion object {
        /** PebbleOS v4.48.4, pebble_process_info.h, PROCESS_INFO_VISIBILITY_HIDDEN. */
        val HIDDEN = 1u shl 1

        /** apps/system/launcher/default/launcher.c. */
        val LAUNCHER = Uuid.parse("dec0424c-0625-4878-b1f2-147e57e83688")

        /** What the watch shows while it loads an app from the phone (apps/system/app_fetch_ui.c). */
        val APP_FETCH = Uuid.parse("674271bc-f4fa-4536-97f3-8849a5ba75a4")
        val LOAD_TIME = 15.seconds
        val START_TIME = 1.seconds

        /** For the watch to delete what the app stored once the app has closed. */
        val SETTLE_TIME = 1.seconds
        val RETRY_DELAY = 30.seconds
        val LAUNCH_TIMEOUT = 60.seconds
        val logger = Logger.withTag("WatchappWatchClearer")
    }
}
