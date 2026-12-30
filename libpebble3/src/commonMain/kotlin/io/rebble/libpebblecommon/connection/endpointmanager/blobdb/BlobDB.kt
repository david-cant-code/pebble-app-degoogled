package io.rebble.libpebblecommon.connection.endpointmanager.blobdb

import co.touchlab.kermit.Logger
import com.russhwolf.settings.ExperimentalSettingsApi
import com.russhwolf.settings.Settings
import com.russhwolf.settings.serialization.decodeValue
import com.russhwolf.settings.serialization.encodeValue
import coredev.BlobDatabase
import io.rebble.libpebblecommon.LibPebbleConfigFlow
import io.rebble.libpebblecommon.NotificationConfigFlow
import io.rebble.libpebblecommon.connection.PebbleIdentifier
import io.rebble.libpebblecommon.database.dao.BlobDbDao
import io.rebble.libpebblecommon.database.dao.BlobDbRecord
import io.rebble.libpebblecommon.database.dao.LockerEntryRealDao
import io.rebble.libpebblecommon.database.dao.NotificationAppRealDao
import io.rebble.libpebblecommon.database.dao.NotificationRuleDao
import io.rebble.libpebblecommon.database.dao.TimelineNotificationRealDao
import io.rebble.libpebblecommon.database.dao.TimelinePinRealDao
import io.rebble.libpebblecommon.database.dao.TimelineReminderRealDao
import io.rebble.libpebblecommon.database.dao.ValueParams
import io.rebble.libpebblecommon.database.dao.VibePatternDao
import io.rebble.libpebblecommon.database.dao.WatchPrefRealDao
import io.rebble.libpebblecommon.database.dao.WeatherAppRealDao
import io.rebble.libpebblecommon.database.entity.AppPrefsEntryDao
import io.rebble.libpebblecommon.database.dao.HealthSettingsEntryRealDao
import io.rebble.libpebblecommon.database.entity.WatchPref
import io.rebble.libpebblecommon.database.entity.HealthStatDao
import io.rebble.libpebblecommon.di.ConnectionCoroutineScope
import io.rebble.libpebblecommon.di.PlatformConfig
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.packets.ProtocolCapsFlag
import io.rebble.libpebblecommon.packets.blobdb.BlobCommand
import io.rebble.libpebblecommon.packets.blobdb.BlobDB2Command
import io.rebble.libpebblecommon.packets.blobdb.BlobDB2Response
import io.rebble.libpebblecommon.packets.blobdb.BlobResponse
import io.rebble.libpebblecommon.services.FirmwareVersion
import io.rebble.libpebblecommon.services.blobdb.BlobDBService
import io.rebble.libpebblecommon.services.blobdb.DbWrite
import io.rebble.libpebblecommon.services.blobdb.WriteType
import io.rebble.libpebblecommon.web.withTimeoutOr
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

data class BlobDbDaos(
    private val lockerEntryDao: LockerEntryRealDao,
    private val notificationsDao: TimelineNotificationRealDao,
    private val timelinePinDao: TimelinePinRealDao,
    private val timelineReminderDao: TimelineReminderRealDao,
    private val notificationAppRealDao: NotificationAppRealDao,
    private val healthSettingsDao: HealthSettingsEntryRealDao,
    private val healthStatDao: HealthStatDao,
    private val vibePatternDao: VibePatternDao,
    private val platformConfig: PlatformConfig,
    private val watchPrefDao: WatchPrefRealDao,
    private val weatherAppDao: WeatherAppRealDao,
    private val appPrefsEntryDao: AppPrefsEntryDao,
    private val notificationRuleDao: NotificationRuleDao,
) {
    fun get(): Set<BlobDbDao<BlobDbRecord>> = buildSet {
        add(lockerEntryDao)
        add(notificationsDao)
        add(timelinePinDao)
        add(timelineReminderDao)
        add(healthSettingsDao)
        add(healthStatDao)
        if (platformConfig.syncNotificationApps) {
            add(notificationAppRealDao)
        }
        add(watchPrefDao)
        add(weatherAppDao)
        add(appPrefsEntryDao)
        // because typing
    } as Set<BlobDbDao<BlobDbRecord>>
    
    fun getVibePatternDao(): VibePatternDao = vibePatternDao
    fun getNotificationRuleDao(): io.rebble.libpebblecommon.database.dao.NotificationRuleDao = notificationRuleDao
}

interface TimeProvider {
    fun now(): Instant
}

class RealTimeProvider : TimeProvider {
    override fun now(): Instant = Clock.System.now()
}

@Serializable
data class DevicesWhichHaveSyncedSettings(val identifiers: Set<String>)

/**
 * Per watch, the pref keys the phone knew when that watch last finished a WatchPrefs sync the phone
 * asked for with MarkAllDirty.
 */
@Serializable
data class SyncedWatchPrefKeys(val keysByDevice: Map<String, Set<String>>) {
    fun covers(device: String, keys: Set<String>): Boolean = keysByDevice[device]?.containsAll(keys) == true
    fun withDevice(device: String, keys: Set<String>) = copy(keysByDevice = keysByDevice + (device to keys))
}

private const val PREF_KEY_SYNCED_WATCH_PREF_KEYS = "syncedWatchPrefKeys"

@OptIn(ExperimentalSettingsApi::class)
internal fun Settings.syncedWatchPrefKeys(): SyncedWatchPrefKeys =
    decodeValue(PREF_KEY_SYNCED_WATCH_PREF_KEYS, SyncedWatchPrefKeys(emptyMap()))

@OptIn(ExperimentalSettingsApi::class)
internal fun Settings.recordSyncedWatchPrefKeys(device: String, keys: Set<String>) =
    encodeValue(PREF_KEY_SYNCED_WATCH_PREF_KEYS, syncedWatchPrefKeys().withDevice(device, keys))

/**
 * Says, once, that a WatchPrefs sync the phone asked for has finished: at the first WatchPrefs
 * SyncDone after the [alreadySeen] ones that arrived before the request was answered.
 */
internal class RequestedPrefSyncDone(private val alreadySeen: Int) {
    private var seen = 0
    private var reported = false

    fun onSyncDone(database: BlobDatabase): Boolean {
        if (database != BlobDatabase.WatchPrefs || reported) return false
        seen++
        if (seen <= alreadySeen) return false
        reported = true
        return true
    }
}

@OptIn(ExperimentalSettingsApi::class)
class BlobDB(
    private val watchScope: ConnectionCoroutineScope,
    private val blobDBService: BlobDBService,
    private val identifier: PebbleIdentifier,
    private val blobDatabases: BlobDbDaos,
    private val timeProvider: TimeProvider,
    private val notificationConfigFlow: NotificationConfigFlow,
    private val settings: Settings,
    private val libPebbleConfigFlow: LibPebbleConfigFlow,
) {
    protected val watchIdentifier: String = identifier.asString

    companion object {
        private val BLOBDB_RESPONSE_TIMEOUT = 10.seconds
        private val QUERY_REFRESH_PERIOD = 1.hours
        private val PREF_KEY_DEVICES_HAVE_SYNCED_SETTINGS = "devicesHaveSyncedSettings"
        private const val NUL_CHAR: Char = '\u0000'

        /**
         * Gravel: longer than the 3 s to end and 3 s to be stopped that the watch gives an app, or its worker, that closes
         * alone. It waits for that before it acts on a change of its apps (PebbleOS v4.48.4, process_manager.c,
         * prv_start_deinit_timer).
         */
        internal val APPS_QUIET_TIME = 7.seconds
    }

    private val logger = Logger.withTag("BlobDB-$watchIdentifier")
    private val random = Random
    // To prevent overlapping insert/delete operations
    private val operationLock = Mutex()
    private val databasesWhichWillSync = MutableStateFlow(setOf(BlobDatabase.WatchPrefs))
    // Gravel: completes once init() has cleared the watch's databases, where it does.
    private val readyForCommands = CompletableDeferred<Unit>()
    // Gravel: runs for APPS_QUIET_TIME after each command that changes the watch's apps.
    @Volatile
    private var appsBusy: Job? = null

    /**
     * Run [query] continually, updating the query timestamp (so that it does not become stale).
     */
    private fun dynamicQuery(
        dao: BlobDbDao<BlobDbRecord>,
        insert: Boolean,
        collector: suspend (items: List<BlobDbRecord>) -> Unit,
    ) {
        val initialTimestamp = timeProvider.now()
        watchScope.launch {
            val tickerFlow = flow {
                while (true) {
                    emit(Unit)
                    delay(QUERY_REFRESH_PERIOD)
                }
            }
            tickerFlow
                .flatMapLatest {
                    logger.d { "dynamicQuery: refreshing (${dao.databaseId()}" }
                    if (insert) {
                        dao.dirtyRecordsForWatchInsert(
                            transport = identifier.asString,
                            timestampMs = timeProvider.now().toEpochMilliseconds(),
                            insertOnlyAfterMs = initialTimestamp.toEpochMilliseconds(),
                        )
                    } else {
                        dao.dirtyRecordsForWatchDelete(
                            transport = identifier.asString,
                            timestampMs = timeProvider.now().toEpochMilliseconds(),
                        )
                    }
                }
                .conflate()
                .distinctUntilChanged()
                .collect { items ->
                    collector(items)
                    // debounce
                    delay(1.seconds)
                }
        }
    }

    fun init(
        watchType: WatchType,
        unfaithful: Boolean,
        previouslyConnected: Boolean,
        capabilities: Set<ProtocolCapsFlag>,
        firmwareVersion: FirmwareVersion,
    ) {
        val params = ValueParams(
            platform = watchType,
            capabilities = capabilities,
            firmwareVersion = firmwareVersion,
            vibePatternDao = blobDatabases.getVibePatternDao(),
            notificationRuleDao = blobDatabases.getNotificationRuleDao(),
            libPebbleConfigFlow = libPebbleConfigFlow,
        )
        val currentPrefKeys = WatchPref.enumeratePrefs().map { it.id }.toSet()
        // Gravel: a watch is asked for all its prefs again once the phone knows keys it did not
        // when that watch last finished such a sync.
        val deviceHasPreviouslySyncedSettings =
            loadDevicePreviousSettingsSyncState().identifiers.contains(identifier.asString) &&
                settings.syncedWatchPrefKeys().covers(identifier.asString, currentPrefKeys)
        watchScope.launch {
            // Watch isn't sending a version response
            val blobDbVersion = if (capabilities.contains(ProtocolCapsFlag.SupportsBlobDbVersion)) {
                val response = blobDBService.send(BlobDB2Command.Version(generateToken()))
                logger.v { "got version response: $response" }
                if (response is BlobDB2Response.VersionResponseCmd) {
                    response.version.get().toInt()
                } else {
                    0
                }
            } else {
                0
            }
            logger.d { "BlobDb version: $blobDbVersion" }

            if (unfaithful || !previouslyConnected) {
                // Mark all of our local DBs not synched (before handling any writes from the watch)
                blobDatabases.get().forEach { db ->
                    db.markAllDeletedFromWatch(identifier.asString)
                }
            }

            var requestedPrefSync: RequestedPrefSyncDone? = null
            if (unfaithful || !deviceHasPreviouslySyncedSettings) {
                if (blobDbVersion >= 1) {
                    // Request a full sync of watch prefs
                    val dirtyResponse = blobDBService.send(
                        BlobDB2Command.MarkAllDirty(
                            generateToken(),
                            BlobDatabase.WatchPrefs,
                        )
                    )
                    logger.v { "Marked all dirty for watch prefs: $dirtyResponse" }
                    if (dirtyResponse is BlobDB2Response.MarkAllDirtyResponse &&
                        dirtyResponse.status.get() == BlobResponse.BlobStatus.Success.value
                    ) {
                        // syncCompletes replays; a SyncDone already in it predates this request.
                        requestedPrefSync = RequestedPrefSyncDone(
                            alreadySeen = blobDBService.syncCompletes.replayCache.count { it == BlobDatabase.WatchPrefs },
                        )
                    }
                }
            }
            val prefSyncToRecord = requestedPrefSync

            watchScope.launch {
                blobDBService.writes.collect { message ->
                    logger.v { "write: $message" }
                    if (message.database == BlobDatabase.WatchPrefs && !deviceHasPreviouslySyncedSettings) {
                        markDeviceHasSyncedSettings()
                    }
                    val effectiveDatabase = effectiveDatabaseFor(message)
                    val dao = blobDatabases.get().find { it.databaseId() == effectiveDatabase }
                    val result = dao?.handleWrite(
                        write = message,
                        transport = identifier.asString,
                        params,
                    ) ?: run {
                        logger.v { "unhandled write: $message (key=${message.key.joinToString()} value=${message.value.joinToString()}" }
                        BlobResponse.BlobStatus.Success
                    }
                    val response = when (message.writeType) {
                        // TODO only one of these during initial sync?
                        WriteType.Write -> BlobDB2Response.WriteResponse(message.token, result)
                        WriteType.WriteBack -> BlobDB2Response.WriteBackResponse(
                            message.token,
                            result
                        )
                    }
                    blobDBService.sendResponse(response)
                }
            }

            if (blobDbVersion >= 1) {
                watchScope.launch {
                    blobDBService.syncCompletes.collect {
                        databasesWhichWillSync.value -= it
                        if (prefSyncToRecord?.onSyncDone(it) == true) {
                            settings.recordSyncedWatchPrefKeys(identifier.asString, currentPrefKeys)
                        }
                    }
                }

                withTimeoutOr(timeout = 30.seconds, block = {
                    databasesWhichWillSync.first { it.isEmpty() }
                }, onTimeout = {
                    logger.w { "Timed out waiting for sync to complete" }
                })
            }

            if (unfaithful || !previouslyConnected) {
                logger.d("unfaithful: wiping DBs on watch")
                // Clear all DBs on watch (whether we have local DBs for them or not)
                BlobDatabase.entries.forEach { db ->
                    if (db.sendClear) {
                        sendWithTimeout(
                            BlobCommand.ClearCommand(
                                token = generateToken(),
                                database = db,
                            )
                        )
                    }
                }
            }

            // Gravel: a change sent over an earlier connection may still be under way.
            markAppsBusy()
            readyForCommands.complete(Unit)
            blobDatabases.get().forEach { db ->
                db.deleteStaleRecords(timeProvider.now().toEpochMilliseconds())
                dynamicQuery(dao = db, insert = true) { dirty ->
                    dirty.forEach { item ->
                        operationLock.withLock {
                            handleInsert(db, item, params, blobDbVersion)
                        }
                    }
                }
                dynamicQuery(dao = db, insert = false) { dirty ->
                    dirty.forEach { item ->
                        operationLock.withLock {
                            handleDelete(db, item)
                        }
                    }
                }
            }
        }
    }

    // The watch firmware sends health settings (activityPreferences, unitsDistance,
    // hrmPreferences, heartRatePreferences) via the WatchPrefs BlobDB, but the phone stores
    // them in HealthParams. Route those keys to the health settings DAO.
    private fun effectiveDatabaseFor(message: DbWrite): BlobDatabase {
        if (message.database != BlobDatabase.WatchPrefs) return message.database
        val key = message.key.toByteArray().decodeToString().trimEnd(NUL_CHAR)
        return when (key) {
            "activityPreferences",
            "unitsDistance",
            "hrmPreferences",
            "heartRatePreferences" -> BlobDatabase.HealthParams
            else -> message.database
        }
    }

    private fun loadDevicePreviousSettingsSyncState() =
        settings.decodeValue(PREF_KEY_DEVICES_HAVE_SYNCED_SETTINGS, DevicesWhichHaveSyncedSettings(emptySet()))

    private fun markDeviceHasSyncedSettings() {
        logger.d { "markDeviceHasSyncedSettings: ${identifier.asString}" }
        val devices = loadDevicePreviousSettingsSyncState()
        settings.encodeValue(
            PREF_KEY_DEVICES_HAVE_SYNCED_SETTINGS,
            devices.copy(identifiers = devices.identifiers + identifier.asString),
        )
    }

    private suspend fun handleInsert(
        db: BlobDbDao<BlobDbRecord>,
        item: BlobDbRecord,
        params: ValueParams,
        blobDbVersion: Int,
    ) {
        val value = item.record.value(params)
        val key = item.record.key()
        val keyString = key.keyAsString(db.databaseId())
        if (value == null) {
            logger.d { "handleInsert: value is null: ${db.databaseId()} $keyString" }
            return
        }
        if (notificationConfigFlow.value.obfuscateContent) {
            logger.d("insert: ${db.databaseId()} $key ($keyString) hashcode: ${item.recordHashcode}")
        } else {
            logger.d("insert: ${db.databaseId()} $keyString - $item")
        }
        val timestamp = item.record.timestamp()
        val command = when {
            timestamp != null && blobDbVersion >= 1 -> {
                logger.v { "inserting with timestamp: $timestamp" }
                BlobCommand.InsertWithTimestampCommand(
                    token = generateToken(),
                    database = db.databaseId(),
                    key = key,
                    value = value,
                    timestamp = timestamp,
                )
            }
            timestamp == null || db.databaseId().supportsLegacyInsert -> BlobCommand.InsertCommand(
                token = generateToken(),
                database = db.databaseId(),
                key = key,
                value = value,
            )
            else -> null
        }
        if (command == null) {
            logger.i { "Not processing insert for ${db.databaseId()}: $keyString because not supported by watch" }
            return
        }
        val bytes = command.serialize().asByteArray()
        val result = sendWithTimeout(command)
        logger.d("insert: result = ${result?.responseValue}")
        when (result?.responseValue) {
            BlobResponse.BlobStatus.Success,
            // Stale = mark as synced (watch will never accept this record)
            BlobResponse.BlobStatus.DataStale-> db.markSyncedToWatch(
                transport = identifier.asString,
                item = item,
                hashcode = item.recordHashcode,
            )

            else -> Unit
        }
    }

    private suspend fun handleDelete(
        db: BlobDbDao<BlobDbRecord>,
        item: BlobDbRecord,
    ) {
        val key = item.record.key()
        val keyString = key.keyAsString(db.databaseId())
        if (notificationConfigFlow.value.obfuscateContent) {
            logger.d("delete: ${db.databaseId()} $key ($keyString) hashcode: ${item.recordHashcode}")
        } else {
            logger.d("delete: ${db.databaseId()} $keyString - $item")
        }
        val result = sendWithTimeout(
            BlobCommand.DeleteCommand(
                token = generateToken(),
                database = db.databaseId(),
                key = key,
            )
        )
        logger.d("delete: result = ${result?.responseValue}")
        if (result?.responseValue == BlobResponse.BlobStatus.Success) {
            db.markDeletedFromWatch(
                transport = identifier.asString,
                item = item,
                hashcode = item.recordHashcode,
            )
        }
    }

    /** Gravel: runs [commands] while no other insert or deletion is sent, [APPS_QUIET_TIME] after the last for an app. */
    suspend fun <T> withAppsQuiet(commands: suspend () -> T): T {
        readyForCommands.await()
        while (true) {
            appsBusy?.join()
            operationLock.withLock { if (appsBusy?.isActive != true) return commands() }
        }
    }

    /** Gravel: for use in [withAppsQuiet]. */
    suspend fun sendAppCommand(command: (token: UShort) -> BlobCommand): BlobResponse.BlobStatus? =
        sendWithTimeout(command(generateToken()))?.responseValue

    private fun generateToken(): UShort {
        return random.nextInt(0, UShort.MAX_VALUE.toInt()).toUShort()
    }

    private suspend fun sendWithTimeout(command: BlobCommand): BlobResponse? =
        withTimeoutOrNull(BLOBDB_RESPONSE_TIMEOUT) {
            blobDBService.send(command)
        }.also { if (command.database.get() == BlobDatabase.App.id) markAppsBusy() }

    private fun markAppsBusy() {
        appsBusy?.cancel()
        appsBusy = watchScope.launch { delay(APPS_QUIET_TIME) }
    }
}

private fun UByteArray.keyAsString(db: BlobDatabase): String = when {
    db.keyIsUuid() -> try {
        Uuid.fromUByteArray(this).toString()
    } catch (_: Exception) {
        ""
    }
    else -> ""
}

private fun BlobDatabase.keyIsUuid(): Boolean = when (this) {
    BlobDatabase.Pin, BlobDatabase.App, BlobDatabase.Reminder, BlobDatabase.Notification -> true
    else -> false
}
