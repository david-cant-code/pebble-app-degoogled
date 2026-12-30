package com.anopticlabs.gravel.locker

import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.anopticlabs.gravel.pkjs.WatchappSessionGate
import com.anopticlabs.gravel.pkjs.WatchesToClearStore
import com.russhwolf.settings.MapSettings
import io.rebble.libpebblecommon.ErrorTracker
import io.rebble.libpebblecommon.LibPebbleAnalytics
import io.rebble.libpebblecommon.WatchConfig
import io.rebble.libpebblecommon.asFlow
import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.connection.ConnectionFailureHandler
import io.rebble.libpebblecommon.connection.ConnectionFailureInfo
import io.rebble.libpebblecommon.connection.CreatePlatformIdentifier
import io.rebble.libpebblecommon.connection.LegacyBtClassicMigrator
import io.rebble.libpebblecommon.connection.PebbleDeviceFactory
import io.rebble.libpebblecommon.connection.PebbleIdentifier
import io.rebble.libpebblecommon.connection.PlatformIdentifier
import io.rebble.libpebblecommon.connection.WatchManager
import io.rebble.libpebblecommon.connection.WebServices
import io.rebble.libpebblecommon.connection.bt.BluetoothState
import io.rebble.libpebblecommon.connection.bt.BluetoothStateProvider
import io.rebble.libpebblecommon.connection.bt.ble.BlePlatformConfig
import io.rebble.libpebblecommon.connection.endpointmanager.blobdb.RealTimeProvider
import io.rebble.libpebblecommon.database.BlobDbDatabaseManager
import io.rebble.libpebblecommon.database.Database
import io.rebble.libpebblecommon.di.ConnectionScope
import io.rebble.libpebblecommon.di.ConnectionScopeFactory
import io.rebble.libpebblecommon.di.ConnectionScopeProperties
import io.rebble.libpebblecommon.di.HackyProvider
import io.rebble.libpebblecommon.di.LibPebbleCoroutineScope
import io.rebble.libpebblecommon.locker.Locker
import io.rebble.libpebblecommon.locker.LockerPBWCache
import io.rebble.libpebblecommon.locker.WebSyncManagerProvider
import io.rebble.libpebblecommon.metadata.WatchColor
import io.rebble.libpebblecommon.services.WatchInfo
import io.rebble.libpebblecommon.web.LockerModelWrapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.time.Clock
import kotlin.uuid.Uuid

/** An in-memory locker database; close it after the test. */
fun testDatabase(context: Context): Database = Room.inMemoryDatabaseBuilder<Database>(context)
    .setDriver(BundledSQLiteDriver())
    .setQueryCoroutineContext(Dispatchers.IO)
    .build()

/** A real [Locker] over [database] and [cache], with no watch, web services or web sync behind it. */
fun testLocker(context: Context, database: Database, cache: LockerPBWCache, scope: CoroutineScope): Locker {
    val settings = MapSettings()
    val libPebbleScope = LibPebbleCoroutineScope(scope.coroutineContext)
    val config = WatchConfig(multipleConnectedWatchesSupported = false).asFlow()
    val blePlatformConfig = BlePlatformConfig(delayBleConnectionsAfterAppStart = false, delayBleDisconnections = false)
    val watchManager = WatchManager(
        knownWatchDao = database.knownWatchDao(),
        pebbleDeviceFactory = PebbleDeviceFactory(),
        createPlatformIdentifier = object : CreatePlatformIdentifier {
            override fun identifier(identifier: PebbleIdentifier, name: String, lastAttemptFailed: Boolean) =
                PlatformIdentifier.SocketPlatformIdentifier("none")
        },
        connectionScopeFactory = object : ConnectionScopeFactory {
            override fun createScope(props: ConnectionScopeProperties): ConnectionScope = error("no watch in this test")
        },
        libPebbleCoroutineScope = libPebbleScope,
        bluetoothStateProvider = object : BluetoothStateProvider {
            override fun init() {}
            override val state = MutableStateFlow(BluetoothState.Disabled)
            override val scanningAvailable = MutableStateFlow(false)
        },
        scanning = HackyProvider { error("no scanning in this test") },
        watchConfig = config,
        clock = Clock.System,
        blePlatformConfig = blePlatformConfig,
        connectionFailureHandler = object : ConnectionFailureHandler {
            override suspend fun handleConnectionFailure(identifier: PebbleIdentifier, color: WatchColor, failure: ConnectionFailureInfo) {}
        },
        analytics = object : LibPebbleAnalytics {
            override fun logEvent(name: String, parameters: Map<String, String>) {}
        },
        blobDbDatabaseManager = object : BlobDbDatabaseManager {
            override suspend fun deleteSyncRecordsForStaleDevices() {}
        },
        settings = settings,
        appContext = AppContext(context),
        legacyBtClassicMigrator = LegacyBtClassicMigrator(database.knownWatchDao(), settings, blePlatformConfig),
    )
    return Locker(
        watchManager = watchManager,
        database = database,
        lockerPBWCache = cache,
        config = config,
        libPebbleCoroutineScope = libPebbleScope,
        clock = Clock.System,
        webServices = object : WebServices {
            override suspend fun fetchLocker(): LockerModelWrapper? = error("no web services in this test")
            override suspend fun removeFromLocker(id: Uuid): Boolean = error("no web services in this test")
            override suspend fun checkForFirmwareUpdate(watch: WatchInfo, force: Boolean) = error("no web services in this test")
            override fun uploadAnalyticsHeartbeat(payload: ByteArray, watchInfo: WatchInfo) = error("no web services in this test")
        },
        webSyncManagerProvider = WebSyncManagerProvider { error("no web sync in this test") },
        timeProvider = RealTimeProvider(),
        errorTracker = ErrorTracker(),
        coroutineScope = libPebbleScope,
        settings = settings,
        watchappSessionGate = WatchappSessionGate(object : WatchesToClearStore {
            override fun load() = emptyMap<Uuid, Set<String>>()
            override suspend fun save(watches: Map<Uuid, Set<String>>) {}
        }),
    )
}

/** A zip archive of [entries]. */
fun zipBytes(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
    ZipOutputStream(out).use { zip ->
        entries.forEach { (name, bytes) ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
    }
}.toByteArray()

fun appInfo(id: Uuid) = """{"uuid":"$id","shortName":"A","versionLabel":"1.0","resources":{"media":[]}}"""
