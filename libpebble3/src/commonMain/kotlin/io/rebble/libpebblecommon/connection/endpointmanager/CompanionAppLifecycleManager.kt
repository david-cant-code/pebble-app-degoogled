package io.rebble.libpebblecommon.connection.endpointmanager

import co.touchlab.kermit.Logger
import com.anopticlabs.gravel.locker.namesApp
import com.anopticlabs.gravel.pkjs.NetworkDenyEnforcement
import com.anopticlabs.gravel.pkjs.shouldRunPkjs
import com.anopticlabs.gravel.pkjs.WatchappSessionGate
import com.anopticlabs.gravel.watchapp.InjectedWatchAppCaptures
import com.anopticlabs.gravel.watchapp.WatchAppCaptures
import com.anopticlabs.gravel.watchapp.relayWatchAppMessages
import com.anopticlabs.gravel.watchapp.startAppSession
import io.rebble.libpebblecommon.LibPebbleConfigFlow
import io.rebble.libpebblecommon.connection.CompanionApp
import io.rebble.libpebblecommon.connection.ConnectedPebble
import io.rebble.libpebblecommon.connection.PebbleIdentifier
import io.rebble.libpebblecommon.database.dao.LockerEntryRealDao
import io.rebble.libpebblecommon.database.entity.LockerEntry
import io.rebble.libpebblecommon.di.ConnectionCoroutineScope
import io.rebble.libpebblecommon.di.LibPebbleCoroutineScope
import io.rebble.libpebblecommon.disk.pbw.PbwApp
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import io.rebble.libpebblecommon.js.CompanionAppDevice
import io.rebble.libpebblecommon.js.PKJSApp
import io.rebble.libpebblecommon.locker.Locker
import io.rebble.libpebblecommon.locker.LockerPBWCache
import io.rebble.libpebblecommon.locker.WatchappPermissionResolver
import io.rebble.libpebblecommon.locker.lockerStoreLock
import io.rebble.libpebblecommon.metadata.pbw.appinfo.PbwAppInfo
import io.rebble.libpebblecommon.WatchConfig
import io.rebble.libpebblecommon.pebblekit.allowsPlatformCompanionSession
import io.rebble.libpebblecommon.pebblekit.launchPlatformSessionGateWatcher
import io.rebble.libpebblecommon.services.WatchInfo
import io.rebble.libpebblecommon.services.app.AppRunStateService
import io.rebble.libpebblecommon.services.appmessage.AppMessageData
import io.rebble.libpebblecommon.services.appmessage.AppMessageResult
import io.rebble.libpebblecommon.services.appmessage.AppMessageService
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.Uuid

class CompanionAppLifecycleManager(
    private val lockerPBWCache: LockerPBWCache,
    private val lockerEntryDao: LockerEntryRealDao,
    private val appRunStateService: AppRunStateService,
    private val appMessagesService: AppMessageService,
    private val locker: Locker,
    private val connectionScope: ConnectionCoroutineScope,
    private val libPebbleConfigFlow: LibPebbleConfigFlow,
    private val libpebbleCoroutineScope: LibPebbleCoroutineScope,
    private val watchappPermissions: WatchappPermissionResolver,
    private val networkDenyEnforcement: NetworkDenyEnforcement,
    private val watchAppCaptures: InjectedWatchAppCaptures,
    private val sessionGate: WatchappSessionGate,
): ConnectedPebble.PKJS, ConnectedPebble.CompanionAppControl {
    companion object {
        private val logger = Logger.withTag(CompanionAppLifecycleManager::class.simpleName!!)
    }

    private lateinit var device: CompanionAppDevice
    private val watch get() = device.identifier.asString

    private var activeAppScope: CoroutineScope = CoroutineScope(Job().also { it.cancel() })

    // Fork: the locker entry whose companion apps are currently running, kept so a
    // watcher-triggered restart can verify the request still targets the live
    // session before acting on it.
    private var currentEntry: LockerEntry? = null

    // Fork: the decisions about when sessions stop, start, and restart live in
    // the coordinator (see its KDoc for the model); this class only supplies the
    // effects, which need the locker DAO, PBW cache, and WebView machinery that
    // unit tests cannot construct.
    private val sessionCoordinator = CompanionSessionCoordinator(
        latestRunningApp = { sessionGate.allowedNow(appRunStateService.runningApp.value, watch) },
        currentSessionApp = { currentEntry?.id },
        mayStart = { sessionGate.tryEnter(this, it, watch) },
        stopSession = {
            try {
                handleAppStop()
            } finally {
                sessionGate.leave(this)
            }
        },
        startSession = { uuid ->
            // Fresh lookup on every start so a permission restart also picks up the
            // newest locker entry for the app.
            // Gravel: under the lock, so a restart during an add waits for the new entry.
            val lockerEntry = lockerStoreLock.withLock { lockerEntryDao.getEntry(uuid) }
            if (lockerEntry != null && !lockerEntry.systemApp) {
                // Gravel: the embedder's capture app is relayed instead of getting companion apps.
                startAppSession(lockerEntry.id, watchAppCaptures,
                    relay = { relayCaptureApp(lockerEntry, it) },
                    companions = { handleNewRunningApp(lockerEntry) })
            }
        },
    )

    private val runningApps: MutableStateFlow<List<CompanionApp>> = MutableStateFlow(emptyList())
    @Deprecated("Use more generic currentCompanionAppSession instead and cast if necessary")
    override val currentPKJSSession: StateFlow<PKJSApp?> = PKJSStateFlow(runningApps)

    override val currentCompanionAppSessions: StateFlow<List<CompanionApp>>
        get() = runningApps.asStateFlow()

    private suspend fun handleAppStop() {
        activeAppScope.cancel()
        currentEntry = null
        runningApps.value.forEach { app ->
            // Don't error out if one app fails to stop
            try {
                app.stop()
            } catch (e: Exception) {
                logger.e(e) { "Error stopping companion app: ${e.message}" }
            }
        }
        runningApps.value = emptyList()
    }

    // Gravel: in the session scope, so stopping the session stops the relay.
    private fun relayCaptureApp(lockerEntry: LockerEntry, captures: WatchAppCaptures) {
        currentEntry = lockerEntry
        val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
            logger.e(throwable) { "Unhandled exception relaying ${lockerEntry.id}: ${throwable.message}" }
        }
        activeAppScope = connectionScope + Job() + CoroutineName("CompanionAppLifecycleManager-${lockerEntry.id}") + exceptionHandler
        activeAppScope.launch {
            relayWatchAppMessages(device.inboundAppMessages(lockerEntry.id), captures) { id ->
                device.sendAppMessageResult(AppMessageResult.ACK(id))
            }
        }
    }

    private suspend fun handleNewRunningApp(lockerEntry: LockerEntry) {
        try {
            currentEntry = lockerEntry
            val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
                logger.e(throwable) { "Unhandled exception in CompanionAppLifecycleManager-${lockerEntry.id}: ${throwable.message}" }
            }
            activeAppScope = connectionScope +
                    Job() +
                    CoroutineName("CompanionAppLifecycleManager-${lockerEntry.id}") +
                    exceptionHandler

            val pbw = PbwApp(lockerPBWCache.getPBWFileForApp(lockerEntry.id, lockerEntry.version, locker))
            // Gravel: companion apps act under the UUID the file declares (IDs, storage, permission reads).
            if (!pbw.namesApp(lockerEntry.id)) {
                logger.w { "Not starting companion apps for ${lockerEntry.id}: its pbw's appinfo names another app" }
                handleAppStop()
                return
            }
            if (runningApps.value.isNotEmpty()) {
                logger.w { "App ${lockerEntry.id} is already running, stopping it before starting a new one" }
                runningApps.value.forEach { it.stop() }
            }

            // Fork: one config snapshot builds the session and seeds the toggle watcher's baseline.
            val watchConfig = libPebbleConfigFlow.value.watchConfig
            // Gravel: one read of the Network grant decides whether the session gets its
            // PebbleKit JS side and seeds the grant watcher's baseline.
            val networkGranted = watchappPermissions
                .isWatchappPermissionGranted(lockerEntry.id, LockerAppPermissionType.Network)
            val newApps = createCompanionApps(pbw, lockerEntry, watchConfig, networkGranted)
            runningApps.value = newApps
            val pkjsRunning = newApps.any { it is PKJSApp }

            val appIncomingChannels = newApps.map { Channel<AppMessageData>(Channel.BUFFERED) }

            newApps.zip(appIncomingChannels).forEach { (app, channel) ->
                app.start(channel.receiveAsFlow())
            }

            activeAppScope.launch {
                device.inboundAppMessages(lockerEntry.id).collect { message ->
                    for (channel in appIncomingChannels) {
                        channel.trySend(message)
                    }
                }
            }

            // Read here, for the watchers below (see CompanionSessionCoordinator.currentGeneration).
            val sessionGeneration = sessionCoordinator.currentGeneration

            // Fork: a PebbleKit toggle flipped while this app runs restarts its session. On
            // activeAppScope, so the watcher ends with the session it restarts.
            activeAppScope.launchPlatformSessionGateWatcher(
                config = libPebbleConfigFlow.flow,
                appInfo = pbw.info,
                pkjsRunning = pkjsRunning,
                builtWith = watchConfig.allowsPlatformCompanionSession(pbw.info, pkjsRunning),
                app = lockerEntry.id,
                sessionGeneration = sessionGeneration,
                requestRestart = sessionCoordinator::requestRestart,
            )

            // Gravel: the session is rebuilt on each change of the app's Network grant from the
            // read above, because what a PebbleKit JS session sets up for the grant is fixed when
            // it starts (a denial the watcher does not see is covered in WebViewJsRunner). The
            // watcher ends with activeAppScope, and a fresh session's watcher starts with no
            // history, so a restart cannot retrigger itself.
            if (pbw.hasPKJS) {
                activeAppScope.launchNetworkGrantWatcher(
                    grant = watchappPermissions
                        .watchappPermissionGranted(lockerEntry.id, LockerAppPermissionType.Network),
                    builtWith = networkGranted,
                    app = lockerEntry.id,
                    sessionGeneration = sessionGeneration,
                    requestRestart = sessionCoordinator::requestRestart,
                )
            }
            // Gravel: a Network-denied session restarts once the switch, or whether it applies,
            // gives another answer than this build to whether it gets its PebbleKit JS side.
            if (pbw.hasPKJS && !networkGranted) {
                activeAppScope.launchDeniedPkjsSwitchWatcher(
                    config = libPebbleConfigFlow.flow,
                    enforcement = networkDenyEnforcement,
                    builtWith = pkjsRunning,
                    app = lockerEntry.id,
                    sessionGeneration = sessionGeneration,
                    requestRestart = sessionCoordinator::requestRestart,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.e(e) { "Failed to init Companion app for app ${lockerEntry.id}: ${e.message}" }
            handleAppStop()
            return
        }
    }

    private fun createCompanionApps(
        pbw: PbwApp,
        lockerEntry: LockerEntry,
        watchConfig: WatchConfig,
        networkGranted: Boolean,
    ): List<CompanionApp> {
        return buildList {
            val runPkjs = shouldRunPkjs(pbw.hasPKJS, networkGranted, networkDenyEnforcement, watchConfig.deniedPkjsWithoutPrimaryLayer)
            if (pbw.hasPKJS && !runPkjs) {
                logger.w { "Not running PebbleKit JS for ${lockerEntry.id}: Network is denied, the primary deny layer is absent and the switch is off or does not apply" }
            }
            val pkjsApp = if (runPkjs) {
                val jsPath = lockerPBWCache.getPKJSFileForApp(lockerEntry.id, lockerEntry.version)
                PKJSApp(
                    device,
                    jsPath,
                    pbw.info,
                    lockerEntry,
                    connectionScope,
                )
            } else null
            pkjsApp?.let { add(it) }
            // Fork: the PebbleKit toggles gate the platform session.
            if (watchConfig.allowsPlatformCompanionSession(pbw.info, pkjsRunning = pkjsApp != null)) {
                createPlatformSpecificCompanionAppControl(
                    device = device,
                    appInfo = pbw.info,
                    pkjsRunning = pkjsApp != null,
                    connectionCoroutineScope = connectionScope,
                    libPebbleCoroutineScope = libpebbleCoroutineScope,
                )?.let {
                    add(it)
                }
            }
        }
    }

    fun init(identifier: PebbleIdentifier, watchInfo: WatchInfo) {
        this.device = CompanionAppDevice(
            identifier,
            watchInfo,
            appMessagesService
        )
        // Fork: session decisions live in CompanionSessionCoordinator; this wiring
        // stays thin so upstream merges only touch the effect lambdas above.
        connectionScope.launch {
            sessionCoordinator.run(sessionGate.allowed(appRunStateService.runningApp, watch))
        }
    }
}

/**
 * Hack to keep backwards compatibilty with the old ConnectedPebble.PKJS interface. It creates a state flow that only
 * exposes PKJSApp instances
 */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
class PKJSStateFlow(private val runningAppStateFlow: StateFlow<List<CompanionApp>>): StateFlow<PKJSApp?> {
    override val value: PKJSApp?
        get() = runningAppStateFlow.value.filterIsInstance<PKJSApp>().firstOrNull()
    override val replayCache: List<PKJSApp?>
        get() = runningAppStateFlow.replayCache.map { it.filterIsInstance<PKJSApp>().firstOrNull() }

    override suspend fun collect(collector: FlowCollector<PKJSApp?>): Nothing {
        runningAppStateFlow.map { it.filterIsInstance<PKJSApp>().firstOrNull() }.collect(collector)
        throw IllegalStateException("This collect should never stop because parent is a state flow")
    }
}

expect fun createPlatformSpecificCompanionAppControl(
    device: CompanionAppDevice,
    appInfo: PbwAppInfo,
    pkjsRunning: Boolean,
    libPebbleCoroutineScope: LibPebbleCoroutineScope,
    connectionCoroutineScope: ConnectionCoroutineScope,
): CompanionApp?
