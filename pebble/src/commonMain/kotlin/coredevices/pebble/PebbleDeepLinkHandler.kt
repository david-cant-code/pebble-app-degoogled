package coredevices.pebble

import co.touchlab.kermit.Logger
import com.eygraber.uri.Uri
import com.anopticlabs.gravel.install.COULD_NOT_OPEN_FILE_MESSAGE
import com.anopticlabs.gravel.install.Deadlined
import com.anopticlabs.gravel.install.FILE_TOO_LARGE_MESSAGE
import com.anopticlabs.gravel.install.INCOMING_FILE_DEADLINE
import com.anopticlabs.gravel.install.IncomingCopy
import com.anopticlabs.gravel.install.IncomingFiles
import com.anopticlabs.gravel.install.SideloadInstaller
import com.anopticlabs.gravel.install.WatchFileKind
import com.anopticlabs.gravel.install.awaitWithin
import com.anopticlabs.gravel.install.deadlineLeft
import com.anopticlabs.gravel.install.shownText
import coredevices.analytics.CoreAnalytics
import coredevices.database.AppstoreSourceDao
import coredevices.libindex.device.IndexPlatformBluetoothAssociations
import coredevices.libindex.device.REQUEST_URI_HOST
import coredevices.pebble.account.PebbleAccount
import coredevices.pebble.services.REBBLE_FEED_URL
import coredevices.pebble.ui.NavBarRoute
import coredevices.pebble.ui.PebbleNavBarRoutes
import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.connection.ConnectedPebble
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.LibPebble
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

expect fun readNameFromContentUri(appContext: AppContext, uri: Uri): String?

interface PebbleDeepLinkHandler {
    val initialLockerSync: StateFlow<Boolean>
    val snackBarMessages: SharedFlow<String>
    val navigateToPebbleDeepLink: StateFlow<RealPebbleDeepLinkHandler.PebbleDeepLink?>

    /**
     * Set when the user taps the "Index 01 background access limited" notification. The Watches
     * screen observes this and re-runs the CompanionDeviceManager association for the paired ring
     * (which needs a foreground Activity), then calls [consumeRequestIndexCompanion].
     */
    val requestIndexCompanion: StateFlow<Boolean>

    val pendingFirmwareSideload: StateFlow<PendingFirmwareSideload?>
    fun consumeRequestIndexCompanion()
    /** Installs [shown] if it is still the waiting firmware; the dialog passes the file it showed. */
    fun confirmPendingFirmwareSideload(shown: PendingFirmwareSideload)
    fun dismissPendingFirmwareSideload(shown: PendingFirmwareSideload)
    fun sideloadFirmware(file: Path)
    fun showMessage(message: String)
    fun handle(uri: Uri?): Boolean

    /** Show a navbar tab on the watch home screen (same mechanism as pebble://navbar links). */
    fun navigateToTab(route: NavBarRoute)
}

data class PendingFirmwareSideload(val file: Path, val fileName: String)

class RealPebbleDeepLinkHandler(
    private val pebbleAccount: PebbleAccount,
    private val libPebble: LibPebble,
    private val analytics: CoreAnalytics,
    private val appstoreSourceDao: AppstoreSourceDao,
    private val incomingFiles: IncomingFiles,
    private val sideloadInstaller: SideloadInstaller,
    // Gravel: measures how much of a handed file's deadline its name lookup used.
    private val timeSource: TimeSource = TimeSource.Monotonic,
    // Gravel: how long a handed file has until it is copied and ready to show.
    private val deadline: Duration = INCOMING_FILE_DEADLINE,
) : PebbleDeepLinkHandler {
    private val logger = Logger.withTag("PebbleDeepLinkHandler")
    private val _initialLockerSync = MutableStateFlow(false)
    override val initialLockerSync: StateFlow<Boolean> = _initialLockerSync.asStateFlow()
    private val _snackBarMessages = MutableSharedFlow<String>(extraBufferCapacity = 5)
    override val snackBarMessages: SharedFlow<String> = _snackBarMessages.asSharedFlow()
    private val _navigateToPebbleDeepLink = MutableStateFlow<PebbleDeepLink?>(null)
    override val navigateToPebbleDeepLink = _navigateToPebbleDeepLink.asStateFlow()
    private val _requestIndexCompanion = MutableStateFlow(false)
    override val requestIndexCompanion: StateFlow<Boolean> = _requestIndexCompanion.asStateFlow()
    private val _pendingFirmwareSideload = MutableStateFlow<PendingFirmwareSideload?>(null)
    override val pendingFirmwareSideload: StateFlow<PendingFirmwareSideload?> =
        _pendingFirmwareSideload.asStateFlow()

    // Gravel: each handed file's arrival number, and the newest firmware arrival made pending, guarded by the lock.
    private val arrivals = MutableStateFlow(0L)
    private val firmwareLock = Mutex()
    private var newestFirmware = 0L

    override fun consumeRequestIndexCompanion() {
        _requestIndexCompanion.value = false
    }

    override fun navigateToTab(route: NavBarRoute) {
        _navigateToPebbleDeepLink.value = PebbleDeepLink(route)
    }

    data class PebbleDeepLink(
        val route: NavBarRoute,
        var consumed: Boolean = false,
    )

    override fun handle(uri: Uri?): Boolean {
        uri ?: return false
        return when {
            uri.scheme == "pebble" -> {
                if (refusedByGravel(uri.host)) return false
                when (uri.host) {
                    CUSTOM_BOOT_CONFIG_URL -> handleBootConfig(uri.path)
                    STORE_URL -> handleAppstore(
                        uri.getQueryParameter(STORE_SOURCE_PARAM) ?: REBBLE_FEED_URL,
                        uri.path,
                    )
                    ADD_STORE_FEED_HOST -> handleAddStoreFeed(uri)
                    NAVBAR_URL -> handleNavbar(uri.path)
                    REGISTER_INDEX_COMPANION_HOST -> handleRegisterIndexCompanion()
                    SHOW_WATCHES_HOST -> handleShowWatches()
//                    UPDATE_WATCH_NOW_HOST -> handleShowWatches(uri.path)
                    else -> false
                }
            }

            uri.scheme == "https" || uri.scheme == "http" -> {
                when {
                    uri.host == GITHUB_OAUTH_CALLBACK_HOST &&
                            uri.pathSegments.firstOrNull() == GITHUB_OAUTH_CALLBACK_PATH -> handleGithubAuth(
                        uri
                    )

                    else -> false
                }
            }

            uri.scheme == "pebblejs" && uri.host?.startsWith("close") == true -> {
                val data = uri.encodedFragment ?: return false
                libPebble.watches.value
                    .filterIsInstance<ConnectedPebbleDevice>()
                    .firstOrNull { it.currentPKJSSession.value != null }
                    ?.currentPKJSSession
                    ?.value
                    ?.triggerOnWebviewClosed(data) ?: run {
                        logger.w { "No PKJS session found, cannot handle webview close" }
                        return false
                    }
                true
            }

            // Gravel: files come only from other apps' content links, copied off the main thread (IncomingFiles).
            uri.scheme == "content" -> handleIncomingFile(uri)
            else -> false
        }
    }

    // Gravel: its messages go through the installer's queue, which keeps them until the home screen collects.
    private fun handleIncomingFile(uri: Uri): Boolean {
        if (!incomingFiles.accepts(uri)) {
            logger.w { "handleIncomingFile: refusing a link Gravel does not read files from" }
            sideloadInstaller.showMessage(COULD_NOT_OPEN_FILE_MESSAGE)
            return false
        }
        // The deadline runs from here: the name lookup and the copy share it.
        val arrived = timeSource.markNow()
        val arrival = arrivals.updateAndGet { it + 1 }
        // Steps that are ready bring the home screen, where they show, forward.
        val showHome = { navigateToTab(PebbleNavBarRoutes.WatchesRoute) }
        GlobalScope.launch {
            val identified = awaitWithin(GlobalScope, deadline, onLate = {}) { incomingFiles.identify(uri) }
            val (name, kind) = when (identified) {
                is Deadlined.Done -> identified.value ?: return@launch
                Deadlined.TimedOut -> return@launch sideloadInstaller.showMessage(COULD_NOT_OPEN_FILE_MESSAGE)
            }
            val left = deadlineLeft(arrived, deadline)
            when (kind) {
                WatchFileKind.App -> sideloadInstaller.offerApp(left, showHome) { incomingFiles.copy(uri, kind) }
                WatchFileKind.LanguagePack -> sideloadInstaller.offerLanguagePack(name, left, showHome) { incomingFiles.copy(uri, kind) }
                WatchFileKind.Firmware -> copyFirmware(uri, name, left, arrival)
            }
        }
        return true
    }

    private suspend fun copyFirmware(uri: Uri, name: String, within: Duration, arrival: Long) {
        val copy = try {
            awaitWithin(GlobalScope, within, onLate = { (it as? IncomingCopy.Copied)?.file?.let(::delete) }) {
                incomingFiles.copy(uri, WatchFileKind.Firmware)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.w(e) { "Couldn't copy a firmware file" }
            null
        }
        when (val result = (copy as? Deadlined.Done)?.value) {
            is IncomingCopy.Copied -> handleFirmware(result.file, name, arrival)
            IncomingCopy.TooLarge -> sideloadInstaller.showMessage(FILE_TOO_LARGE_MESSAGE)
            IncomingCopy.Unreadable, null -> sideloadInstaller.showMessage(COULD_NOT_OPEN_FILE_MESSAGE)
        }
    }

    // Gravel: the firmware file that arrived last wins, whichever copy finishes first; an earlier arrival is deleted.
    private suspend fun handleFirmware(file: Path, fileName: String, arrival: Long) {
        logger.v { "handleFirmware()" }
        val previous = firmwareLock.withLock {
            if (arrival < newestFirmware) return delete(file)
            newestFirmware = arrival
            _pendingFirmwareSideload.getAndUpdate { PendingFirmwareSideload(file, shownText(fileName)) }
        }
        previous?.let { delete(it.file) }
        navigateToTab(PebbleNavBarRoutes.WatchesRoute)
    }

    override fun confirmPendingFirmwareSideload(shown: PendingFirmwareSideload) {
        if (!_pendingFirmwareSideload.compareAndSet(shown, null)) return
        sideloadFirmware(shown.file)
    }

    override fun dismissPendingFirmwareSideload(shown: PendingFirmwareSideload) {
        if (!_pendingFirmwareSideload.compareAndSet(shown, null)) return
        delete(shown.file)
    }

    private fun delete(file: Path) {
        try {
            SystemFileSystem.delete(file, mustExist = false)
        } catch (e: Exception) {
            logger.w(e) { "Couldn't delete a firmware file" }
        }
    }

    override fun showMessage(message: String) {
        _snackBarMessages.tryEmit(message)
    }

    override fun sideloadFirmware(file: Path) {
        GlobalScope.launch {
            val watches = withTimeoutOrNull(CONNECTED_WATCH_TIMEOUT) {
                libPebble.watches
                    .map { it.filterIsInstance<ConnectedPebble.Firmware>() }
                    .first { it.isNotEmpty() }
            }
            if (watches == null) {
                logger.w { "sideloadFirmware: no connected watch after $CONNECTED_WATCH_TIMEOUT" }
                _snackBarMessages.tryEmit("Failed to sideload firmware: no connected watch")
                return@launch
            }
            logger.i { "sideloadFirmware: sideloading to ${watches.size} watch(es)" }
            navigateToTab(PebbleNavBarRoutes.WatchesRoute)
            _snackBarMessages.tryEmit("Sideloading firmware...")
            watches.forEach {
                it.sideloadFirmware(file)
            }
        }
    }

    private fun handleBootConfig(path: String?): Boolean {
        logger.d { "handleBootConfig()" }
        val token = parseTokenFrom(path)
        if (path == null || token == null) {
            logger.w("couldn't find token")
            return false
        }
        GlobalScope.launch {
            pebbleAccount.setToken(token = token, bootUrl = path)
            _initialLockerSync.value = true
            libPebble.requestLockerSync().await()
            libPebble.checkForFirmwareUpdates(false)
            _initialLockerSync.value = false
            analytics.logEvent("rebble.logged-in")
        }
        return true
    }

    private fun handleAppstore(storeUrl: String, path: String?): Boolean {
        if (path == null) {
            return false
        }
        logger.v { "handleAppstore: $path" }
        GlobalScope.launch {
            val appId = path.removePrefix("/").removeSuffix("/")
            val store = appstoreSourceDao.getAllEnabledSourcesFlow().firstOrNull()?.find {
                it.url == storeUrl
            }
            if (store == null) {
                _snackBarMessages.tryEmit("Failed to find app in enabled feeds")
                return@launch
            }
            val route = PebbleNavBarRoutes.LockerAppRoute(
                uuid = null,
                storedId = appId,
                storeSource = store.id,
            )
            _navigateToPebbleDeepLink.value = PebbleDeepLink(route)
        }
        return true
    }

    private fun handleAddStoreFeed(uri: Uri): Boolean {
        val route = parseAddStoreFeedFrom(uri) ?: run {
            logger.w { "handleAddStoreFeed: expected pebble://$ADD_STORE_FEED_HOST/{name}/{url}" }
            return false
        }
        _navigateToPebbleDeepLink.value = PebbleDeepLink(route)
        return true
    }

    private fun handleShowWatches(): Boolean {
        val route = PebbleNavBarRoutes.WatchesRoute
        _navigateToPebbleDeepLink.value = PebbleDeepLink(route)
        return true
    }

    // Show the Watches tab and ask it to (re-)register the paired ring as a companion device.
    private fun handleRegisterIndexCompanion(): Boolean {
        _navigateToPebbleDeepLink.value = PebbleDeepLink(PebbleNavBarRoutes.WatchesRoute)
        _requestIndexCompanion.value = true
        return true
    }

    private fun handleNavbar(path: String?): Boolean {
        if (path == null) {
            return false
        }
        logger.v { "handleNavbar: $path" }
        return when (path.removePrefix("/").removeSuffix("/")) {
            "index" -> {
                _navigateToPebbleDeepLink.value = PebbleDeepLink(PebbleNavBarRoutes.IndexRoute)
                true
            }

            else -> false
        }
    }

    private fun handleGithubAuth(uri: Uri): Boolean {
        val code = uri.getQueryParameter("code")
        val state = uri.getQueryParameter("state")
        val error = uri.getQueryParameter("error")
        if (state == null) {
            logger.w("handleGithubAuth: state is null")
            return false
        }
        return true
    }

    companion object {
        private val CONNECTED_WATCH_TIMEOUT = 60.seconds
        private const val CUSTOM_BOOT_CONFIG_URL: String = "custom-boot-config-url"
        private const val STORE_URL: String = "appstore"
        private const val STORE_SOURCE_PARAM: String = "source"
        private const val ADD_STORE_FEED_HOST: String = "add-store-feed"
        private const val NAVBAR_URL: String = "navbar"
        private val SHOW_WATCHES_HOST = "show-watches"
//        private val UPDATE_WATCH_NOW_HOST = "update-watch-now"
        private val REGISTER_INDEX_COMPANION_HOST = IndexPlatformBluetoothAssociations.REQUEST_URI_HOST

        /**
         * Gravel: `pebble://` hosts it refuses. It never issues the ring's companion request (upstream sends it from a
         * notification Gravel does not have), so any page or app could otherwise raise that prompt. Gravel has no
         * Rebble sign-in, and handling that sign-in's return link would still start a locker sync and a firmware
         * update check.
         */
        internal fun refusedByGravel(host: String?): Boolean =
            host == REGISTER_INDEX_COMPANION_HOST || host == CUSTOM_BOOT_CONFIG_URL
        val NOTIFICATION_INTENT_URI_SHOW_WATCHES = Uri.parse("pebble://${SHOW_WATCHES_HOST}")
        val NOTIFICATION_INTENT_URI_REGISTER_INDEX_COMPANION = Uri.parse("pebble://${REGISTER_INDEX_COMPANION_HOST}")
//        val NOTIFICATION_INTENT_URI_UPDATE_NOW = Uri.parse("pebble://${UPDATE_WATCH_NOW_HOST}")
        private const val GITHUB_OAUTH_CALLBACK_HOST: String = "cloud.repebble.com"
        private const val GITHUB_OAUTH_CALLBACK_PATH: String = "githubAuth"
        private val TOKEN_REGEX = Regex("access_token=(.*)&t=")
        private val logger = Logger.withTag("PebbleDeepLinkHandler")

        /** `pebble://add-store-feed/{name}/{url}`, both segments percent-encoded. */
        internal fun parseAddStoreFeedFrom(uri: Uri): PebbleNavBarRoutes.AppstoreSettingsRoute? {
            val segments = uri.pathSegments
            if (segments.size != 2) return null
            val (name, url) = segments
            if (name.isBlank() || url.isBlank()) return null
            return PebbleNavBarRoutes.AppstoreSettingsRoute(
                addSourceName = name,
                addSourceUrl = url,
            )
        }

        internal fun parseTokenFrom(path: String?): String? {
            if (path == null) {
                logger.w("handleBootConfig: path is null")
                return null
            }
            val bootConfigUrl: String = path.replaceFirst("/", "")
            val token = TOKEN_REGEX.find(bootConfigUrl)?.groups?.get(1)?.value
            return token
        }
    }
}