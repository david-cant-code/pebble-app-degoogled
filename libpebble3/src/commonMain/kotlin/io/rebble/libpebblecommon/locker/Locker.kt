package io.rebble.libpebblecommon.locker

import co.touchlab.kermit.Logger
import com.anopticlabs.gravel.locker.BUILT_IN_WATCH_APP_IDS
import com.anopticlabs.gravel.locker.MAX_PBW_DOWNLOAD_BYTES
import com.anopticlabs.gravel.locker.MAX_PKJS_BYTES
import com.anopticlabs.gravel.locker.isUsablePkjsCopy
import com.anopticlabs.gravel.locker.passesGravelChecks
import com.anopticlabs.gravel.locker.PbwDownloadGate
import com.anopticlabs.gravel.locker.PbwDownloadRefused
import com.anopticlabs.gravel.locker.PbwRequestApp
import com.anopticlabs.gravel.locker.askGateOnEveryHop
import com.anopticlabs.gravel.pkjs.WatchappSessionGate
import com.anopticlabs.gravel.watchapp.isRegularFile
import com.anopticlabs.gravel.watchapp.sha256Hex
import com.russhwolf.settings.Settings
import com.russhwolf.settings.set
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.CancellationException
import io.ktor.utils.io.readRemaining
import io.rebble.libpebblecommon.ErrorTracker
import io.rebble.libpebblecommon.WatchConfigFlow
import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.LockerApi
import io.rebble.libpebblecommon.connection.PebbleIdentifier
import io.rebble.libpebblecommon.connection.UserFacingError
import io.rebble.libpebblecommon.connection.WatchManager
import io.rebble.libpebblecommon.connection.WebServices
import io.rebble.libpebblecommon.connection.endpointmanager.blobdb.TimeProvider
import io.rebble.libpebblecommon.database.Database
import io.rebble.libpebblecommon.database.dao.LockerEntryRealDao
import io.rebble.libpebblecommon.database.entity.CompanionApp
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import io.rebble.libpebblecommon.database.entity.LockerEntry
import io.rebble.libpebblecommon.database.entity.LockerEntryAppstoreData
import io.rebble.libpebblecommon.database.entity.LockerEntryPlatform
import io.rebble.libpebblecommon.di.LibPebbleCoroutineScope
import io.rebble.libpebblecommon.disk.pbw.PbwApp
import io.rebble.libpebblecommon.disk.pbw.readAtMost
import io.rebble.libpebblecommon.disk.pbw.toLockerEntry
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.web.LockerModelWrapper
import io.rebble.libpebblecommon.web.WebSyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlinx.io.Source
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class WebSyncManagerProvider(val webSyncManager: () -> WebSyncManager)

class Locker(
    private val watchManager: WatchManager,
    database: Database,
    private val lockerPBWCache: LockerPBWCache,
    private val config: WatchConfigFlow,
    private val libPebbleCoroutineScope: LibPebbleCoroutineScope,
    private val clock: Clock,
    private val webServices: WebServices,
    private val webSyncManagerProvider: WebSyncManagerProvider,
    private val timeProvider: TimeProvider,
    private val errorTracker: ErrorTracker,
    private val coroutineScope: LibPebbleCoroutineScope,
    private val settings: Settings,
    private val watchappSessionGate: WatchappSessionGate,
) : LockerApi {
    private val lockerEntryDao = database.lockerEntryDao()
    private val timelinePinDao = database.timelinePinDao()
    private val timelineReminderDao = database.timelineReminderDao()
    private val lockerAppPermissionDao = database.lockerAppPermissionDao()

    companion object {
        private val logger = Logger.withTag("Locker")
        private val PREF_KEY_HAVE_INSERTED_SYSTEM_APPS_AT_CORRECT_POSITION = "have_inserted_system_apps_at_correct_position_v4"
    }

    override suspend fun sideloadApp(pbwPath: Path): Boolean = sideloadAppWithPermissions(pbwPath, emptyMap())

    // Gravel
    override suspend fun sideloadAppWithPermissions(
        pbwPath: Path,
        permissions: Map<LockerAppPermissionType, PermissionSetting>,
    ): Boolean =
        try {
            sideloadApp(pbwApp = PbwApp(pbwPath), loadOnWatch = true, permissions = permissions)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e(e) { "Error while sideloading app" }
            errorTracker.reportError(UserFacingError.FailedToSideloadApp("Error while sideloading app"))
            false
        }

    /**
     * Get the locker contents, filtered by type/search query. Limit this, so that you don't run
     * out of memory if there is a particularly large locker.
     */
    override fun getLocker(
        type: AppType,
        searchQuery: String?,
        limit: Int
    ): Flow<List<LockerWrapper>> =
        lockerEntryDao.getAllFlow(type.code, searchQuery, limit)
            .map { entries ->
                entries.mapNotNull { app ->
                    app.wrap(config)
                }
            }

    override fun getAllLockerBasicInfo(): Flow<List<AppBasicProperties>> {
        return lockerEntryDao.getAllBasicInfoFlow().map {
            it.mapNotNull { entry ->
                val appType = AppType.fromString(entry.type) ?: return@mapNotNull null
                AppBasicProperties(
                    id = entry.id,
                    title = entry.title,
                    type = appType,
                    developerName = entry.developerName,
                )
            }
        }
    }

    override fun getAllLockerUuids(): Flow<List<Uuid>> {
        return lockerEntryDao.getAllUuidsFlow()
    }

    override fun getLockerApp(id: Uuid): Flow<LockerWrapper?> {
        return lockerEntryDao.getEntryFlow(id).map { it?.wrap(config) }
    }

    override suspend fun setAppOrder(id: Uuid, order: Int) {
        libPebbleCoroutineScope.async {
            lockerEntryDao.setOrder(id, order, config.value.lockerSyncLimitV2)
        }.await()
    }

    override suspend fun waitUntilAppSyncedToWatch(id: Uuid, identifier: PebbleIdentifier, timeout: Duration): Boolean {
        logger.v { "waitUntilAppSyncedToWatch $id" }
        try {
            withTimeout(timeout) {
                // Gravel: a reset takes the app off the watch and adds it back.
                watchappSessionGate.awaitAllowed(id, identifier.asString)
                lockerEntryDao.dirtyRecordsForWatchInsert(
                    identifier = identifier.asString,
                    timestampMs = timeProvider.now().toEpochMilliseconds(),
                    insertOnlyAfterMs = timeProvider.now().toEpochMilliseconds(),
                ).filter { entries ->
                    // Wait until there is no match for this app in the dirty records
                    entries.find { entry ->
                        entry.record.id == id
                    } == null
                }.first()
            }
            logger.v { "waitUntilAppSyncedToWatch $id done!" }
            return true
        } catch (_: TimeoutCancellationException) {
            logger.w { "waitUntilAppSyncedToWatch: timed out" }
            return false
        }
    }

    override suspend fun removeApp(id: Uuid): Boolean {
        val lockerEntry = lockerEntryDao.getEntry(id)
        if (lockerEntry == null) {
            logger.e { "removeApp: not found: $id" }
            return false
        }
        logger.d { "Deleting app: $lockerEntry" }
        lockerPBWCache.deleteApp(id)
        if (!lockerEntry.sideloaded) {
            // Need to remove from remote locker (and only process deletion if that succeeds)
            if (!webServices.removeFromLocker(id)) {
                logger.w { "Failed to remove from remote locker" }
                errorTracker.reportError(UserFacingError.FailedToRemovePbwFromLocker("Failed to remove app from remote locker"))
                return false
            }
        }
        lockerEntryDao.markForDeletion(id)
        timelinePinDao.markAllForDeletionByParentIdsWithReminders(listOf(id), timelineReminderDao)
        // A removed app's explicit permission grants must not outlive it. PBW UUIDs are
        // self-declared, so a row left behind would be inherited by any later install
        // claiming the same UUID (sideloads included), silently bypassing the
        // deny-by-default baseline without fresh consent. Deleting here also matches
        // the platform convention that uninstalling an app forfeits its grants.
        lockerAppPermissionDao.deleteByAppUuid(id)
        if (lockerEntry.sideloaded) {
            logger.d { "Requesting locker sync after removing sideloaded app" }
            // If it was sideloaded, trigger a resync (in case the same app is in the locker).
            webSyncManagerProvider.webSyncManager().requestLockerSync()
        }
        return true
    }

    override suspend fun addAppToLocker(app: io.rebble.libpebblecommon.web.LockerEntry) {
        val orderIndex = orderIndexForInsert(AppType.fromString(app.type) ?: AppType.Watchface)
        val entry = app.asEntity(orderIndex)
        var setAside = emptyList<Path>()
        // Gravel: a listing added over an installed app resets that app's access settings, as removing the app does.
        lockerAppPermissionDao.storeWithPermissions(
            entry.id,
            LockerAppPermissionType.entries.associateWith { PermissionSetting.FollowGlobal },
            undo = { lockerPBWCache.putBack(setAside) },
        ) {
            // Gravel: the cache finds a file by app and version, so the replaced app's file could be taken for the listing's.
            setAside = lockerPBWCache.setAside(entry.id)
            lockerEntryDao.insertOrReplaceAndOrder(entry, config.value.lockerSyncLimitV2)
            // Not rethrown: the entry is stored by now. A file left here goes at the app's next cache miss.
            runCatching { lockerPBWCache.deleteApp(entry.id) }
                .onFailure { logger.w(it) { "Could not delete the replaced app's file" } }
        }
    }

    override suspend fun addAppsToLocker(apps: List<io.rebble.libpebblecommon.web.LockerEntry>) {
        lockerEntryDao.insertOrReplaceAndOrder(apps.map { app ->
            val orderIndex = orderIndexForInsert(AppType.fromString(app.type) ?: AppType.Watchface)
            app.asEntity(orderIndex)
        }, config.value.lockerSyncLimitV2)
    }

    suspend fun getApp(uuid: Uuid): LockerEntry? = lockerEntryDao.getEntry(uuid)

    // Gravel
    override suspend fun cachedPbwSha256(id: Uuid): String? = withContext(Dispatchers.IO) {
        getApp(id)?.let { lockerPBWCache.cachedPbwFile(id, it.version) }?.let { sha256Hex(it) }
    }

    // Gravel
    override suspend fun sideloadAppWithoutLaunch(pbwPath: Path, id: Uuid): Boolean =
        try {
            val pbwApp = PbwApp(pbwPath)
            Uuid.parse(pbwApp.info.uuid) == id && sideloadApp(pbwApp = pbwApp, loadOnWatch = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.e(e) { "Error while sideloading app without launch" }
            false
        }

    suspend fun update(locker: LockerModelWrapper) {
        logger.d("update: ${locker.locker.applications.size}")
        val existingApps = lockerEntryDao.getAll().associateBy { it.id }.toMutableMap()
        val toInsert = locker.locker.applications.mapNotNull { new ->
            val newEntity = new.asEntity(orderIndexForInsert(AppType.fromString(new.type) ?: AppType.Watchface))
            // Preferred source for this UUID failed this sync; don't downgrade existing entry
            // to a fallback source's (potentially older) entry. Leave the DB row alone.
            if (newEntity.id in locker.failedToFetchUuids) return@mapNotNull null
            val existing = existingApps.remove(newEntity.id)
            if (existing == null) {
                newEntity
            } else {
                val newWithExistingLocalProps = newEntity.copy(
                    orderIndex = existing.orderIndex,
                    active = existing.active,
                    grantedPermissions = existing.grantedPermissions,
                )
                if (newWithExistingLocalProps != existing && !existing.sideloaded) {
                    newWithExistingLocalProps
                } else {
                    null
                }
            }
        }
        logger.d { "inserting: ${toInsert.map { "${it.id} / ${it.title}" }}" }
        lockerEntryDao.insertOrReplaceAndOrder(toInsert, config.value.lockerSyncLimitV2)
        logger.v { "Failed to fetch: ${locker.failedToFetchUuids}" }
        val toDelete = existingApps.mapNotNull {
            when {
                it.value.sideloaded -> null
                it.value.systemApp -> null
                // Don't delete from locker if we just failed to fetch updated version
                it.key in locker.failedToFetchUuids -> null
                else -> it.key
            }
        }
        logger.d { "deleting: $toDelete" }
        lockerEntryDao.markAllForDeletion(toDelete)
        timelinePinDao.markAllForDeletionByParentIdsWithReminders(toDelete, timelineReminderDao)
        // Same invariant as removeApp: an app's explicit permission grants must not
        // outlive its locker entry, because PBW UUIDs are self-declared and a later
        // install claiming a departed app's UUID would inherit them without fresh
        // consent. This sync path is unreachable while the fork is permanently
        // signed out (fetchLocker always returns null), but it must stay safe if an
        // upstream merge or a future sync backend ever revives it.
        toDelete.forEach { lockerAppPermissionDao.deleteByAppUuid(it) }
        performCacheCleanup()
    }

    /**
     * Sideload an app to the watch.
     * This will insert the app into the locker database and optionally install it/launch it on the watch.
     * @param pbwApp The app to sideload.
     * @param loadOnWatch Whether to fully install the app on the watch (launch it). Defaults to true.
     * @param permissions Gravel: stored for the app with [storeWithPermissions].
     */
    suspend fun sideloadApp(
        pbwApp: PbwApp,
        loadOnWatch: Boolean,
        permissions: Map<LockerAppPermissionType, PermissionSetting> = emptyMap(),
    ): Boolean {
        logger.d { "Sideloading app ${pbwApp.info.longName}" }
        // Gravel: storing it would replace that built-in's locker entry.
        if (Uuid.parse(pbwApp.info.uuid) in BUILT_IN_WATCH_APP_IDS) {
            logger.w { "Refusing a PBW that claims a built-in watch app's id" }
            return false
        }
        if (!pbwApp.passesGravelChecks()) {
            logger.w { "Refusing a PBW that fails Gravel's file checks" }
            return false
        }
        val type = if (pbwApp.info.watchapp.watchface) AppType.Watchface else AppType.Watchapp
        val lockerEntry = pbwApp.toLockerEntry(clock.now(), orderIndexForInsert(type))
        // Gravel: the permissions go in before the PBW and the entry; a failed store also drops the new PBW.
        val tasks = lockerAppPermissionDao.storeWithPermissions(
            lockerEntry.id,
            permissions,
            undo = { lockerPBWCache.deleteApp(lockerEntry.id) },
        ) {
            lockerPBWCache.deleteApp(lockerEntry.id)  // Clear old version(s) if re-sideloading
            pbwApp.source().buffered().use {
                lockerPBWCache.addPBWFileForApp(lockerEntry.id, pbwApp.info.versionLabel, it)
            }
            val tasks = if (loadOnWatch) {
                watchManager.watches.value.filterIsInstance<ConnectedPebbleDevice>().map {
                    libPebbleCoroutineScope.async {
                        val entryStatus = lockerEntryDao.existsOnWatch(
                            it.identifier.asString,
                            lockerEntry.id
                        ).drop(1).first()
                        if (entryStatus) {
                            logger.d { "App synced, launching" }
                            it.launchApp(lockerEntry.id)
                        }
                    }
                }
            } else {
                null
            }
            lockerEntryDao.insertOrReplaceAndOrder(lockerEntry, config.value.lockerSyncLimitV2)
            tasks
        }
        performCacheCleanup()
        return try {
            withTimeout(40.seconds) {
                tasks?.awaitAll()
                true
            }
        } catch (e: TimeoutCancellationException) {
            logger.w { "Timeout while waiting for app to sync+launch on watches" }
            false
        }
    }

    private suspend fun performCacheCleanup() {
        val entries = lockerEntryDao.getAllBasicInfo()
        lockerPBWCache.cleanupCache(entries)
    }

    fun init(libPebble: LibPebble) {
        coroutineScope.launch {
            lockerPBWCache.init()
            val needToInsertAllSystemApps =
                !settings.getBoolean(PREF_KEY_HAVE_INSERTED_SYSTEM_APPS_AT_CORRECT_POSITION, false)
            settings[PREF_KEY_HAVE_INSERTED_SYSTEM_APPS_AT_CORRECT_POSITION] = true
            insertSystemApps(force = needToInsertAllSystemApps)
        }
        coroutineScope.launch {
            libPebble.watches.map { watches -> watches.filterIsInstance<ConnectedPebbleDevice>().firstOrNull() }
                .flatMapLatest { connectedWatch ->
                    connectedWatch?.runningApp ?: flowOf(null)
                }
                .distinctUntilChanged()
                .collect {
                    if (it != null) {
                        maybeSetActiveWatchface(it, onlyIfNotAlreadySet = false)
                    }
                }
        }
    }

    private suspend fun insertSystemApps(force: Boolean) {
        val lockerApps = getAllLockerBasicInfo()
            .first()
            .map { it.id }
        val systemAppsToInsert =
            SystemApps.entries.filter { force || !lockerApps.contains(it.uuid) }
                .map { systemApp ->
                    LockerEntry(
                        id = systemApp.uuid,
                        version = "",
                        title = systemApp.name,
                        type = systemApp.type.code,
                        developerName = "",
                        configurable = false,
                        "",
                        platforms = systemApp.compatiblePlatforms.map {
                            LockerEntryPlatform(
                                lockerEntryId = systemApp.uuid,
                                sdkVersion = "",
                                processInfoFlags = 0,
                                name = it.codename,
                                pbwIconResourceId = 0,
                            )
                        },
                        systemApp = true,
                        orderIndex = systemApp.defaultOrder,
                        capabilities = emptyList(),
                    )
                }

        if (systemAppsToInsert.isNotEmpty()) {
            lockerEntryDao.insertOrReplaceAndOrder(systemAppsToInsert, config.value.lockerSyncLimitV2)
        }
    }

    override fun restoreSystemAppOrder() {
        libPebbleCoroutineScope.launch {
            insertSystemApps(force = true)
        }
    }

    override val activeWatchface: StateFlow<LockerWrapper?> =
        lockerEntryDao.getActiveWatchface().map { it?.wrap(config) }.stateIn(libPebbleCoroutineScope, SharingStarted.Eagerly, null)

    fun maybeSetActiveWatchface(uuid: Uuid, onlyIfNotAlreadySet: Boolean) {
        libPebbleCoroutineScope.launch {
            val currentActive = activeWatchface.value
            if (currentActive != null && onlyIfNotAlreadySet) {
                return@launch
            }
            val entry = getApp(uuid)
            if (entry?.type == AppType.Watchface.code && currentActive?.properties?.id != uuid) {
                lockerEntryDao.setActive(uuid)
                if (config.value.orderWatchfacesByLastUsed) {
                    setAppOrder(uuid, 0)
                }
            }
        }
    }
}

fun SystemApps.wrap(order: Int): LockerWrapper.SystemApp = LockerWrapper.SystemApp(
    properties = AppProperties(
        id = uuid,
        type = type,
        title = displayName,
        developerName = "Pebble",
        platforms = compatiblePlatforms.map {
            AppPlatform(
                watchType = it,
                screenshotImageUrl = null,
                listImageUrl = null,
                iconImageUrl = null,
            )
        },
        version = null,
        hearts = null,
        category = null,
        iosCompanion = null,
        androidCompanion = null,
        order = order,
        developerId = null,
        storeId = null,
        sourceLink = null,
        capabilities = emptyList(),
    ),
    systemApp = this,
)

fun LockerEntry.wrap(config: WatchConfigFlow): LockerWrapper? {
    if (systemApp) {
        return findSystemApp(id)?.wrap(orderIndex)
    }
    val type = AppType.fromString(type) ?: return null
    return LockerWrapper.NormalApp(
        properties = AppProperties(
            id = id,
            type = type,
            title = title,
            developerName = developerName,
            platforms = platforms.mapNotNull platforms@{
                val platform = WatchType.fromCodename(it.name) ?: return@platforms null
                AppPlatform(
                    watchType = platform,
                    screenshotImageUrl = it.screenshotImageUrl,
                    listImageUrl = it.listImageUrl,
                    iconImageUrl = it.iconImageUrl,
                    description = it.description,
                )
            },
            version = version,
            hearts = appstoreData?.hearts,
            category = category,
            iosCompanion = iosCompanion,
            androidCompanion = androidCompanion,
            order = orderIndex,
            developerId = appstoreData?.developerId,
            storeId = appstoreData?.storeId,
            sourceLink = appstoreData?.sourceLink,
            capabilities = AppCapability.fromString(capabilities),
        ),
        sideloaded = sideloaded,
        configurable = configurable,
        sync = orderIndex < config.value.lockerSyncLimitV2,
    )
}

fun findSystemApp(uuid: Uuid): SystemApps? = SystemApps.entries.find { it.uuid == uuid }

fun io.rebble.libpebblecommon.web.LockerEntry.asEntity(orderIndex: Int): LockerEntry {
    val uuid = Uuid.parse(uuid)
    return LockerEntry(
        id = uuid,
        version = version ?: "", // FIXME
        title = title,
        type = type,
        developerName = developer.name,
        configurable = isConfigurable,
        pbwVersionCode = pbw?.releaseId ?: "", // FIXME
        category = category,
        sideloaded = false,
        appstoreData = LockerEntryAppstoreData(
            hearts = hearts,
            developerId = developer.id,
            timelineEnabled = isTimelineEnabled ?: false,
            removeLink = links.remove,
            shareLink = links.share,
            pbwLink = pbw?.file ?: "", // FIXME
            userToken = userToken,
            sourceLink = source,
            storeId = id,
        ),
        platforms = hardwarePlatforms.map { platform ->
            LockerEntryPlatform(
                lockerEntryId = uuid,
                sdkVersion = platform.sdkVersion,
                processInfoFlags = platform.pebbleProcessInfoFlags,
                name = platform.name,
                screenshotImageUrl = platform.images.screenshot,
                listImageUrl = platform.images.list,
                iconImageUrl = platform.images.icon,
                pbwIconResourceId = pbw?.iconResourceId ?: 0,
                description = platform.description,
            )
        },
        iosCompanion = companions.ios?.let {
            CompanionApp(
                id = it.id,
                icon = it.icon,
                name = it.name,
                url = it.url,
                required = it.required,
                pebblekitVersion = it.pebblekitVersion,
            )
        },
        androidCompanion = companions.android?.let {
            CompanionApp(
                id = it.id,
                icon = it.icon,
                name = it.name,
                url = it.url,
                required = it.required,
                pebblekitVersion = it.pebblekitVersion,
            )
        },
        orderIndex = orderIndex,
        capabilities = buildList {
            capabilities?.let { addAll(it) }
            if (isTimelineEnabled == true) { add(AppCapability.Timeline.code) }
        },
    )
}

expect fun getLockerPBWCacheDirectory(context: AppContext): Path
expect fun getLockerPBWCacheLegacyDirectory(context: AppContext): Path?

class StaticLockerPBWCache(
    context: AppContext,
    private val httpClient: HttpClient,
    private val errorTracker: ErrorTracker,
    private val downloadGate: PbwDownloadGate,
) : LockerPBWCache(context) {
    private val logger = Logger.withTag("StaticLockerPBWCache")
    // Gravel: asks the gate again for each redirect.
    private val pbwClient by lazy { httpClient.config { install(askGateOnEveryHop(downloadGate)) } }

    override suspend fun handleCacheMiss(appId: Uuid, version: String, locker: Locker): Path? {
        logger.d { "handleCacheMiss: $appId" }
        return download(appId, version) { locker.getApp(appId) }
    }

    /** Gravel: apart from the locker, so jvm tests can run it. [entry] looks the app up at each call. */
    internal suspend fun download(appId: Uuid, version: String, entry: suspend () -> LockerEntry?): Path? {
        val app = entry()
        val pbwUrl = app?.appstoreData?.pbwLink ?: return null
        val title = app.title
        val pbwPath = pathForApp(appId, version)
        // Gravel: starts with the app's id, so deleteApp also clears one that a killed process left.
        val partPath = Path("$pbwPath.${Uuid.random()}.part")
        // Gravel: the embedding app may refuse the download.
        if (!downloadGate.mayDownload(pbwUrl, appId, title)) {
            logger.i { "pbw download refused" }
            return null
        }
        return try {
            withTimeout(20.seconds) {
                logger.d { "get: $pbwUrl" }
                try {
                    // Gravel: streamed (ktor 3.5.1: HttpStatement.execute(block) skips SaveBody, which get() runs) and
                    // read to one byte past the cap, so a larger file is refused without being read whole.
                    pbwClient.prepareGet(pbwUrl) { attributes.put(PbwRequestApp, appId to title) }.execute { response ->
                        if (!response.status.isSuccess()) {
                            logger.i("http call failed: $response")
                            errorTracker.reportError(UserFacingError.FailedToDownloadPbw("Error fetching pbw: ${response.status.description}"))
                            return@execute null
                        }
                        val body = response.bodyAsChannel().readRemaining(MAX_PBW_DOWNLOAD_BYTES + 1)
                        if (body.request(MAX_PBW_DOWNLOAD_BYTES + 1)) {
                            logger.w { "pbw download over $MAX_PBW_DOWNLOAD_BYTES bytes" }
                            errorTracker.reportError(UserFacingError.FailedToDownloadPbw("Error fetching pbw: the file is too large"))
                            return@execute null
                        }
                        // Gravel: under the lock, no add or sideload replaces the entry or deletes the part before the move.
                        lockerStoreLock.withLock {
                            if (entry()?.appstoreData?.pbwLink != pbwUrl) {
                                logger.i { "pbw download dropped, the app's listing changed" }
                                return@execute null
                            }
                            try {
                                SystemFileSystem.sink(partPath).use { sink -> body.transferTo(sink) }
                                SystemFileSystem.atomicMove(partPath, pbwPath)
                            } finally {
                                SystemFileSystem.delete(partPath, mustExist = false)
                            }
                        }
                        logger.d { "Successfully fetched pbw to: $pbwPath" }
                        pbwPath
                    }
                } catch (_: PbwDownloadRefused) {
                    logger.i { "pbw download refused at a redirect" }
                    null
                } catch (e: IOException) {
                    logger.w(e) { "Error fetching pbw: ${e.message}" }
                    errorTracker.reportError(UserFacingError.FailedToDownloadPbw("Error fetching pbw: ${e.message}"))
                    null
                }
            }
        } catch (_: TimeoutCancellationException) {
            logger.w { "Timeout fetching pbw" }
            null
        }
    }
}

abstract class LockerPBWCache(private val context: AppContext) {
    private val cacheDir = getLockerPBWCacheDirectory(context)
    private val pkjsCacheDir = Path(cacheDir, "pkjs")

    // A store install writes its locker row first and the PBW arrives later as a file-only
    // write, which no database flow ever surfaces, so consumers of the cached PBWs (the
    // PebbleKit companion registry) need this signal to know the set of files changed.
    private val _pbwFilesChanged = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Emits after a PBW file is added to or removed from the cache. */
    val pbwFilesChanged: Flow<Unit> = _pbwFilesChanged

    fun init() {
        migrateFromLegacyIfNeeded(context)
    }

    companion object {
        const val DEFAULT_STORAGE_LIMIT_BYTES = 50L * 1024 * 1024 // 50 MB

        /** Gravel: the app a cached PBW is stored for, read from the name [pathForApp] gave it; null for a name of another form. */
        fun appIdOf(pbwPath: Path): Uuid? = Uuid.parseOrNull(pbwPath.name.substringBefore('_'))
    }

    private fun migrateFromLegacyIfNeeded(context: AppContext) {
        val legacyDir = getLockerPBWCacheLegacyDirectory(context) ?: return
        migrateFiles(from = legacyDir, to = cacheDir)
        migrateFiles(from = Path(legacyDir, "pkjs"), to = pkjsCacheDir)
        runCatching { SystemFileSystem.delete(legacyDir) }
    }

    private fun migrateFiles(from: Path, to: Path) {
        if (!SystemFileSystem.exists(from)) return
        SystemFileSystem.createDirectories(to, false)
        SystemFileSystem.list(from).forEach { file ->
            if (SystemFileSystem.metadataOrNull(file)?.isRegularFile == true) {
                val dest = Path(to, file.name)
                if (!SystemFileSystem.exists(dest)) {
                    moveFile(file, dest)
                }
                runCatching { SystemFileSystem.delete(file) }
            }
        }
        runCatching { SystemFileSystem.delete(from) }
    }

    private fun moveFile(src: Path, dest: Path) {
        try {
            SystemFileSystem.atomicMove(src, dest)
        } catch (_: Exception) {
            SystemFileSystem.sink(dest).buffered().use { sink ->
                SystemFileSystem.source(src).buffered().use { source ->
                    source.transferTo(sink)
                }
            }
            SystemFileSystem.delete(src)
        }
    }

    /**
     * Removes cached PBW files for store apps to stay within the storage limit.
     * Sideloaded apps are NEVER deleted (they can't be re-fetched).
     * [allEntries] should include all locker entries.
     * [storageLimitBytes] total size limit for the pbw cache directory.
     */
    fun cleanupCache(allEntries: List<LockerEntryRealDao.DbAppBasicProperties>, storageLimitBytes: Long = DEFAULT_STORAGE_LIMIT_BYTES) {
        if (!SystemFileSystem.exists(cacheDir)) return
        val allFiles = SystemFileSystem.list(cacheDir)
            .filter { SystemFileSystem.metadataOrNull(it)?.isRegularFile == true }
        val totalSize = allFiles.sumOf { SystemFileSystem.metadataOrNull(it)?.size ?: 0L }
        if (totalSize <= storageLimitBytes) return
        val deletable = allEntries
            .filter { !it.sideloaded }
            .sortedByDescending { it.orderIndex }
            .map { it.id.toString() }
        var bytesFreed = 0L
        val needed = totalSize - storageLimitBytes
        for (appIdStr in deletable) {
            if (bytesFreed >= needed) break
            allFiles.forEach { file ->
                if (file.name.startsWith(appIdStr)) {
                    bytesFreed += SystemFileSystem.metadataOrNull(file)?.size ?: 0L
                    SystemFileSystem.delete(file, mustExist = false)
                    val pkjsFile = Path(pkjsCacheDir, "$appIdStr.js")
                    if (SystemFileSystem.exists(pkjsFile)) {
                        SystemFileSystem.delete(pkjsFile, mustExist = false)
                    }
                }
            }
        }
    }

    protected fun pathForApp(appId: Uuid, version: String): Path {
        SystemFileSystem.createDirectories(cacheDir, false)
        return Path(cacheDir, "${appId}_${version}.pbw")
    }

    /**
     * PBWs already on disk. Unlike [getPBWFileForApp] this never falls through to
     * [handleCacheMiss], so it is safe to call from a binder/IPC entry point where an
     * untrusted caller must not be able to induce a network fetch.
     */
    fun cachedPbwPaths(): List<Path> {
        if (!SystemFileSystem.exists(cacheDir)) return emptyList()
        return SystemFileSystem.list(cacheDir).filter { path ->
            path.name.endsWith(".pbw") &&
                SystemFileSystem.metadataOrNull(path)?.isRegularFile == true
        }
    }

    /** Gravel: the PBW cached for [appId] at [version], or null; like [cachedPbwPaths], never fetches. Reads the disk. */
    fun cachedPbwFile(appId: Uuid, version: String): Path? = pathForApp(appId, version).takeIf(::isRegularFile)

    protected fun pkjsPathForApp(appId: Uuid): Path {
        SystemFileSystem.createDirectories(pkjsCacheDir, false)
        return Path(pkjsCacheDir, "$appId.js")
    }

    protected abstract suspend fun handleCacheMiss(appId: Uuid, version: String, locker: Locker): Path?

    suspend fun getPBWFileForApp(appId: Uuid, version: String, locker: Locker): Path {
        val pbwPath = pathForApp(appId, version)
        return if (SystemFileSystem.exists(pbwPath)) {
            pbwPath
        } else {
            // Gravel: upstream deletes the app's other cached versions here, whatever another caller is storing.
            storedMeanwhileOrCleared(appId, version) { locker.getApp(appId)?.version }?.let { return it }
            val fetched = handleCacheMiss(appId, version, locker)
                ?: error("Failed to find PBW file for app $appId")
            _pbwFilesChanged.tryEmit(Unit)
            fetched
        }
    }

    /**
     * Gravel: [appId]'s PBW at [version] if another caller stored it meanwhile. If none did, deletes the app's other
     * cached versions, unless the app is installed at another version by now. Apart from the locker, so jvm tests can
     * run it.
     */
    internal suspend fun storedMeanwhileOrCleared(appId: Uuid, version: String, installedVersion: suspend () -> String?): Path? =
        lockerStoreLock.withLock {
            val pbwPath = pathForApp(appId, version)
            if (SystemFileSystem.exists(pbwPath)) return pbwPath
            if ((installedVersion() ?: version) == version) deleteApp(appId)
            null
        }

    fun addPBWFileForApp(appId: Uuid, version: String, source: Source) {
        val targetPath = pathForApp(appId, version)
        SystemFileSystem.sink(targetPath).use { sink ->
            source.transferTo(sink)
        }
        _pbwFilesChanged.tryEmit(Unit)
    }

    private fun sanitizeJS(js: String): String {
        // Replace non-breaking spaces with regular spaces
        return js.replace("\u00a0", " ")
    }

    fun getPKJSFileForApp(appId: Uuid, version: String): Path {
        val pkjsPath = pkjsPathForApp(appId)
        val appPath = pathForApp(appId, version)
        return when {
            // Gravel: a copy over the cap is not used; the code is extracted again with the capped read. Gravel's own
            // copy can be over the cap, since bytes that are not UTF-8 are written as three-byte replacement
            // characters; such code is extracted again each time.
            isUsablePkjsCopy(pkjsPath) -> pkjsPath
            SystemFileSystem.exists(appPath) -> {
                SystemFileSystem.createDirectories(pkjsCacheDir, false)
                val pbwApp = PbwApp(pathForApp(appId, version))
                pbwApp.getPKJSFile().use { source ->
                    // Gravel: capped like the other files read from a PBW.
                    val js = sanitizeJS(source.readAtMost(MAX_PKJS_BYTES, "pebble-js-app.js"))
                    SystemFileSystem.sink(pkjsPath).buffered().use { sink ->
                        sink.writeString(js)
                    }
                }
                pkjsPath
            }

            else -> error("Failed to find PBW file for app $appId while extracting JS")
        }
    }

    fun clearPKJSFileForApp(appId: Uuid) {
        val pkjsPath = pkjsPathForApp(appId)
        if (SystemFileSystem.exists(pkjsPath)) {
            SystemFileSystem.delete(pkjsPath, mustExist = false)
        }
    }

    /**
     * Gravel: renames [appId]'s PBWs so that the cache no longer finds them and [deleteApp] still does, and deletes the
     * code extracted from them. Returns the paths they had, for [putBack].
     */
    internal fun setAside(appId: Uuid): List<Path> {
        clearPKJSFileForApp(appId)
        val pbws = cachedPbwPaths().filter { it.name.startsWith(appId.toString()) }
        val moved = mutableListOf<Path>()
        try {
            pbws.forEach { SystemFileSystem.atomicMove(it, setAsidePath(it)); moved += it }
        } catch (e: IOException) {
            putBack(moved)
            throw e
        }
        _pbwFilesChanged.tryEmit(Unit)
        return pbws
    }

    internal fun putBack(pbws: List<Path>) {
        pbws.forEach { SystemFileSystem.atomicMove(setAsidePath(it), it) }
        _pbwFilesChanged.tryEmit(Unit)
    }

    private fun setAsidePath(pbw: Path) = Path("$pbw.replaced")

    // Gravel: deletes here, in clearPKJSFileForApp and in cleanupCache accept a file that is gone before the call; one
    // that another caller deletes during it still throws.
    fun deleteApp(appId: Uuid) {
        clearPKJSFileForApp(appId)
        if (SystemFileSystem.exists(cacheDir)) {
            SystemFileSystem.list(cacheDir).forEach {
                // Delete all pbws for this uuid
                if (it.name.startsWith(appId.toString())) {
                    SystemFileSystem.delete(it, mustExist = false)
                }
            }
        }
        _pbwFilesChanged.tryEmit(Unit)
    }
}

fun orderIndexForInsert(type: AppType) = when (type) {
    AppType.Watchface -> -1
    AppType.Watchapp -> SystemApps.entries.size
}
