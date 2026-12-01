package coredevices.pebble.ui

import CommonRoutes
import CoreAppVersion
import NextBugReportContext
import PlatformUiContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.Launch
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DoNotDisturb
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.ViewModel
import co.touchlab.kermit.Logger
import coredevices.whisper.isWhisperSupported
import com.anopticlabs.gravel.firmware.FirmwarePickerRoute
import com.anopticlabs.gravel.ui.NotebookSettingsChoices
import com.anopticlabs.gravel.ui.NotebookSettingsText
import com.anopticlabs.gravel.ui.PhoneCalendarFirstStep
import com.anopticlabs.gravel.ui.fontGrowth
import com.anopticlabs.gravel.ui.phoneCalendarFirstStep
import com.anopticlabs.gravel.ui.phoneCalendarRefusalText
import com.anopticlabs.gravel.ui.rememberNotebookTab
import com.anopticlabs.gravel.ui.rememberTextModels
import com.anopticlabs.gravel.ui.textModelsSummary
import com.anopticlabs.gravel.weather.WeatherConsentDialog
import com.anopticlabs.gravel.ui.notebookWatchAppSettings
import com.russhwolf.settings.Settings
import com.russhwolf.settings.set
import coredevices.CoreBackgroundSync
import coredevices.EnableExperimentalDevices
import coredevices.analytics.AnalyticsBackend
import coredevices.analytics.setUser
import coredevices.coreapp.util.AppUpdate
import coredevices.coreapp.util.AppUpdateState
import coredevices.pebble.PebbleFeatures
import coredevices.pebble.Platform
import coredevices.pebble.account.BootConfigProvider
import coredevices.pebble.account.PebbleAccount
import coredevices.pebble.health.HealthSyncTracker
import coredevices.pebble.health.PlatformHealthSync
import coredevices.pebble.rememberLibPebble
import coredevices.pebble.ui.SettingsIds.EnableActivityInsights
import coredevices.pebble.ui.SettingsIds.EnableHealthPlatformSync
import coredevices.pebble.ui.SettingsIds.EnableHealthTracking
import coredevices.pebble.ui.SettingsIds.EnableSleepInsights
import coredevices.pebble.ui.SettingsIds.OfflineSpeechRecognition
import coredevices.pebble.weather.WeatherFetcher
import coredevices.util.weatherOn
import coredevices.util.withWeatherOff
import coredevices.ui.ConfirmDialog
import coredevices.ui.CoreLinearProgressIndicator
import coredevices.ui.M3Dialog
import coredevices.ui.SignInDialog
import coredevices.util.CoreConfig
import coredevices.util.CoreConfigHolder
import coredevices.util.Permission
import coredevices.util.PermissionRequester
import coredevices.util.granted
import coredevices.util.emailOrNull
import coredevices.util.models.CactusSTTMode
import coredevices.util.transcription.serverHostPort
import coredevices.util.transcription.validateServerUrl
import coredevices.util.models.ModelDownloadStatus
import coredevices.util.models.ModelInfo
import coredevices.util.models.ModelManager
import coredevices.util.models.RecommendedModel
import coredevices.util.rememberUiContext
import coredevices.util.transcription.PlatformSpeechRecognizer
import coredevices.util.transcription.SpokenLanguageOptions
import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.auth.auth
import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.connection.ConnectedPebble
import io.rebble.libpebblecommon.connection.KnownPebbleDevice
import io.rebble.libpebblecommon.database.entity.HRMonitoringInterval
import io.rebble.libpebblecommon.database.entity.HealthGender
import io.rebble.libpebblecommon.js.PKJSApp
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.packets.ProtocolCapsFlag
import io.rebble.libpebblecommon.services.FirmwareVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import coreapp.pebble.generated.resources.Res
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import coredevices.pebble.PebbleDeepLinkHandler
import org.koin.compose.viewmodel.koinViewModel
import theme.CoreAppTheme
import theme.ThemeProvider
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

enum class TopLevelType(val displayName: String) {
    Phone("Phone"),
    Watch("Watch"),
    All("All"),
    Notifications("Notifications"),
    ;

    fun icon(platform: Platform) = when (this) {
        Phone -> when (platform) {
            Platform.Android -> Icons.Default.PhoneAndroid
            Platform.IOS -> Icons.Default.PhoneIphone
        }
        Watch -> Icons.Default.Watch
        All -> Icons.AutoMirrored.Filled.List
        Notifications -> Icons.Default.Notifications
    }

    fun show(type: TopLevelType): Boolean = when (this) {
        All -> true
        else -> this == type
    }
}

enum class Section(val title: String, val icon: ImageVector) {
    About("About", Icons.Default.Info),
    Support("Get Help", Icons.Default.SupportAgent),
    Defaults("Defaults", Icons.Default.Tune),
    QuickLaunch("Quick Launch", Icons.Default.RocketLaunch), // watch only
    NotificationsWatch("Notifications", Icons.Default.Notifications), // watch only
    General("General", Icons.Default.Settings),
    Notebook("Notebook", Icons.Outlined.EditNote), // Gravel
    Apps("Apps", Icons.Default.Apps),
    Battery("Battery (Not available without telemetry)", Icons.Default.BatteryFull),
    Calendar("Phone Calendar", Icons.Default.CalendarMonth), // Gravel: it also holds the Notebook's phone calendar settings
    Health("Health", Icons.AutoMirrored.Filled.DirectionsRun),
    AI("AI", Icons.Default.AutoAwesome), // Gravel
    Speech("Speech Recognition", Icons.Default.Mic), // Gravel: opened from AI, see parent()
    Display("Display", Icons.Default.DarkMode), // watch only
    Weather("Weather", Icons.Default.Cloud),
    Notifications("Notifications", Icons.Default.Notifications),
    Time("Time", Icons.Default.Schedule), // watch only
    Timeline("Timeline", Icons.Default.Timeline), // watch only
    QuietTime("Quiet Time", Icons.Default.DoNotDisturb),
    Connectivity("Connectivity", Icons.Default.Wifi),
    Music("Music", Icons.Default.MusicNote),
    Other("Other", Icons.Default.MoreHoriz), // watch only
    Diagnostics("Diagnostics", Icons.Default.Timeline),
    Debug("Debug", Icons.Default.BugReport),
}

fun Section.navigatesDirectlyTo(): NavBarRoute? = when (this) {
    Section.Battery -> PebbleNavBarRoutes.BatterySettingsRoute
    else -> null
}

/** Gravel: the section whose page lists this one; such a section stays out of the top-level list. */
fun Section.parent(): Section? = when (this) {
    Section.Speech -> Section.AI
    else -> null
}

/** Gravel: the sections the top-level Settings list shows, given the visible items' sections. */
internal fun topLevelSections(itemSections: Set<Section>): List<Section> =
    Section.entries.filter { section ->
        section.parent() == null && (section in itemSections || section.navigatesDirectlyTo() != null)
    }

/**
 * Gravel: the Manage Offline Models note under Local Only and Local (with Rebble Fallback), naming a mode with a
 * fallback that the dropdown offers now, or how to get one (the server modes appear once a self-hosted server is set).
 */
internal fun offlineAccuracyNote(mode: CactusSTTMode, serverConfigured: Boolean, rebbleAvailable: Boolean): String? {
    if (mode != CactusSTTMode.LocalOnly && mode != CactusSTTMode.RebbleFallback) return null
    val lead = "Offline speech recognition can be less accurate."
    return when {
        rebbleAvailable && (mode == CactusSTTMode.RebbleFallback || !serverConfigured) ->
            "$lead Rebble (with Local Fallback) tries Rebble first and falls back to this phone."
        serverConfigured -> "$lead Server (with Local Fallback) tries your server first and falls back to this phone."
        else -> "$lead Setting up a Self-hosted Server adds Server (with Local Fallback), which tries the server first and falls back to this phone."
    }
}

/** Gravel: the config the model prompt saves once its download starts; every other speech setting is kept. */
internal fun configAfterModelPrompt(current: CoreConfig, mode: CactusSTTMode, modelName: String): CoreConfig =
    current.copy(sttConfig = current.sttConfig.copy(mode = mode, modelName = modelName))

/** Gravel: what [installed] lists, read again each time [status] emits. */
internal fun installedModelsFlow(status: Flow<ModelDownloadStatus>, installed: () -> List<String>): Flow<List<String>> =
    status.map { installed() }

/** Gravel: the explanation under "Use the Server on Mobile Data", or null where the switch is not offered. */
internal fun serverOnMobileDataNote(mode: CactusSTTMode, phoneHasModel: Boolean): String? {
    val lead = "When this is off, audio goes to your server only while this phone is using Wi-Fi that isn't marked metered."
    return when {
        mode == CactusSTTMode.RemoteOnly -> "$lead Otherwise, watch dictation doesn't work and Notebook recordings wait for Wi-Fi."
        mode != CactusSTTMode.RemoteFirst && mode != CactusSTTMode.LocalFirst -> null
        !phoneHasModel -> "$lead Otherwise, watch dictation doesn't work until this phone has a speech model, and Notebook recordings wait for Wi-Fi."
        mode == CactusSTTMode.RemoteFirst ->
            "$lead Otherwise, watch dictation, Notebook recordings of 30 seconds or less and recordings from the ring are " +
                "transcribed on this phone, and longer recordings wait for Wi-Fi."
        else -> "$lead Otherwise, watch dictation is transcribed on this phone, and Notebook recordings the phone can't transcribe wait for Wi-Fi."
    }
}

/**
 * Gravel: Flaky Network Mode is offered in the two modes with a server and a phone fallback, while
 * the phone has its speech model; without one the mode changes nothing.
 */
internal fun showsFlakyNetworkMode(mode: CactusSTTMode, phoneHasModel: Boolean): Boolean =
    phoneHasModel && (mode == CactusSTTMode.RemoteFirst || mode == CactusSTTMode.LocalFirst)

internal const val FLAKY_NETWORK_MODE_NOTE =
    "Turn this on if watch dictation fails because of your connection. The watch gives up if the " +
        "words don't come back within 15 seconds, so with this on, watch dictation is transcribed " +
        "on this phone instead of your server, and so are Notebook recordings from the watch and the ring."

object SettingsIds {
    const val OfflineSpeechRecognition = "OfflineSpeechRecognition"
    const val EnableHealthTracking = "EnableHealthTracking"
    const val EnableActivityInsights = "EnableActivityInsights"
    const val EnableSleepInsights = "EnableSleepInsights"
    const val EnableHealthPlatformSync = "EnableHealthPlatformSync"
    const val HealthHeight = "HealthHeight"
    const val HealthWeight = "HealthWeight"
    const val HealthAge = "HealthAge"
    const val HealthGenderId = "HealthGender"
    const val HealthImperialUnits = "HealthImperialUnits"
    const val HrmEnabled = "HrmEnabled"
    const val HrmMeasurementInterval = "HrmMeasurementInterval"
    const val HrmActivityTracking = "HrmActivityTracking"
}

data class SettingsItem(
    val id: String? = null,
    val title: String,
    val topLevelType: TopLevelType,
    val section: Section,
    val keywords: String = "",
    val show: () -> Boolean = { true },
    val badge: String? = null,
    private val item: @Composable () -> Unit,
    val isDebugSetting: Boolean,
    val onDisplayed: (@Composable () -> Unit)? = null,
) {
    @Composable
    fun Item() {
        onDisplayed?.invoke()
        item()
    }
}

private val ELEVATION = 0.dp

@Composable
fun settingsBadgeTotal(): Int {
    val permissionRequester: PermissionRequester = koinInject()
    val missingPermissions by permissionRequester.missingPermissions.collectAsState()
    val coreConfigHolder: CoreConfigHolder = koinInject()
    val coreConfig by coreConfigHolder.config.collectAsState()
    val permissionBadgeCount = if (coreConfig.hidePermissionWarningBadges) 0 else missingPermissions.size
    val appUpdate: AppUpdate = koinInject()
    val updateState by appUpdate.updateAvailable.collectAsState()
    val updatesAvailable = when (updateState) {
        AppUpdateState.NoUpdateAvailable -> 0
        is AppUpdateState.UpdateAvailable -> 1
    }
    // Fork: the third slot is an unseen What's-new notice. It keys on
    // lastSeenWhatsNewVersion, like the About item badge and the popup itself, so
    // acknowledging the notice anywhere clears all three together.
    val whatsNewUnseen = if (coreConfig.lastSeenWhatsNewVersion < WHATS_NEW_VERSION) 1 else 0
    return permissionBadgeCount + updatesAvailable + whatsNewUnseen
}

private val logger = Logger.withTag("WatchSettingsScreen")

sealed interface RequestedLocalSTTMode {
    val mode: CactusSTTMode

    object Disabled : RequestedLocalSTTMode {
        override val mode = CactusSTTMode.RemoteOnly
    }

    data class Enabled(
        override val mode: CactusSTTMode,
        val modelName: String
    ) : RequestedLocalSTTMode
}

class WatchSettingsScreenViewModel : ViewModel() {
    val searchState = SearchState()
    var selectedTopLevelType by mutableStateOf(TopLevelType.Phone)
}

data class SettingsItemsState(
    val rawSettingsItems: List<SettingsItem>,
    val debugOptionsEnabled: Boolean,
    val anyWatchSupportsSettingsSync: Boolean,
    val coreConfig: CoreConfig,
    val healthTrackingEnabled: Boolean,
    val notebookShown: Boolean = false,
)

@Composable
fun rememberSettingsItemsState(navBarNav: NavBarNav?, snackbarDisplay: SnackbarDisplay): SettingsItemsState? {
    val libPebble = rememberLibPebble()
    val libPebbleConfig by libPebble.config.collectAsState()
    val coreConfigHolder: CoreConfigHolder = koinInject()
    val coreConfig by coreConfigHolder.config.collectAsState()
    val themeProvider: ThemeProvider = koinInject()
    val settings: Settings = koinInject()
    val currentTheme by themeProvider.theme.collectAsState()
    val pebbleFeatures = koinInject<PebbleFeatures>()
    val pebbleAccount = koinInject<PebbleAccount>()
    val loggedIn by pebbleAccount.loggedIn.collectAsState()
    val coreUser by Firebase.auth.authStateChanged.map {
        it?.emailOrNull
    }.distinctUntilChanged()
        .collectAsState(Firebase.auth.currentUser?.emailOrNull)
    val scope = rememberCoroutineScope()
    val appContext = koinInject<AppContext>()
    val appVersion = koinInject<CoreAppVersion>()
    val platform = koinInject<Platform>()
    val modelManager: ModelManager = koinInject()
    val nextBugReportContext: NextBugReportContext = koinInject()
    val appUpdate: AppUpdate = koinInject()
    val updateState by appUpdate.updateAvailable.collectAsState()
    val (showCopyTokenDialog, setShowCopyTokenDialog) = remember { mutableStateOf(false) }
    val coreBackgroundSync: CoreBackgroundSync = koinInject()
    if (showCopyTokenDialog) {
        PKJSCopyTokenDialog(onDismissRequest = { setShowCopyTokenDialog(false) })
    }
    var showHealthStatsDialog by remember { mutableStateOf(false) }
    val showFakeHealthDataDialog = remember { mutableStateOf(false) }
    var showSignInDialog by remember { mutableStateOf(false) }
    var debugOptionsEnabled by remember { mutableStateOf(settings.showDebugOptions()) }
    var pendingSTTModeDialog by remember { mutableStateOf<CactusSTTMode?>(null) }
    var showSpokenLanguageDialog by remember { mutableStateOf(false) }
    var showServerDialog by remember { mutableStateOf(false) }
    // Fork: the server modes are offered only while a valid server URL is set.
    val serverConfigured = coreConfig.sttConfig.serverUrl?.let { validateServerUrl(it) == null } == true
    val modelDownloadState by modelManager.modelDownloadStatus.collectAsState()
    if (showServerDialog) {
        SelfHostedServerDialog(onDismissRequest = { showServerDialog = false })
    }
    if (showSpokenLanguageDialog) {
        SpokenLanguagePickerDialog(
            selectedCode = coreConfig.sttConfig.spokenLanguage,
            onLanguageSelected = { code ->
                coreConfigHolder.update(
                    coreConfig.copy(
                        sttConfig = coreConfig.sttConfig.copy(spokenLanguage = code)
                    )
                )
                showSpokenLanguageDialog = false
            },
            onDismissRequest = { showSpokenLanguageDialog = false },
        )
    }
    pendingSTTModeDialog?.let { pendingSTTMode ->
        val recommendation by produceState<Pair<RecommendedModel, ModelInfo>?>(null) {
            withContext(Dispatchers.Default) {
                // The speed probe runs once per install before the first
                // pick, so a slow phone is offered a tier it can run.
                modelManager.ensureSpeedMeasured()
                val recommendedSTTModel = modelManager.getRecommendedSTTModel()
                val models = modelManager.getAvailableSTTModels()
                val info = models.firstOrNull { it.slug == recommendedSTTModel.modelSlug }
                if (info == null) {
                    snackbarDisplay.showSnackbar("Error occurred. Please try again later.")
                    logger.e { "Recommended model $recommendedSTTModel not found in available models: ${models.map { it.slug }}" }
                    pendingSTTModeDialog = null
                } else {
                    value = recommendedSTTModel to info
                }
            }
        }
        val (recommendedSTTModel, recommendedModelFinal) = recommendation ?: return@let
        ModelDownloadPromptDialog(
            recommended = recommendedSTTModel,
            downloadSizeInMb = recommendedModelFinal.sizeInMB,
            onGetRecommended = {
                scope.launch {
                    if (!modelManager.downloadSTTModel(recommendedModelFinal, allowMetered = true)) {
                        snackbarDisplay.showSnackbar("Error starting download. Please try again later.")
                        logger.e { "Failed to start download for recommended model ${recommendedModelFinal.slug}" }
                    } else {
                        coreConfigHolder.update(
                            configAfterModelPrompt(
                                coreConfigHolder.config.value,
                                pendingSTTMode,
                                recommendedModelFinal.slug,
                            )
                        )
                    }
                    pendingSTTModeDialog = null
                }
            },
            onDismiss = {
                pendingSTTModeDialog = null
            }
        )
    }
    if (showHealthStatsDialog) {
        HealthStatsDialog(
            libPebble = libPebble,
            onDismissRequest = { showHealthStatsDialog = false },
        )
    }
    ConfirmDialog(
        show = showFakeHealthDataDialog,
        title = "Populate fake health data",
        text = "This will wipe all existing health data and replace it with 30 days of fake data. This cannot be undone.",
        confirmText = "Wipe & Populate",
        onConfirm = {
            scope.launch { libPebble.populateDebugHealthData() }
        },
    )
    if (showSignInDialog) {
        SignInDialog(
            onDismiss = { showSignInDialog = false }
        )
    }
    val modelDownloadStatus by modelManager.modelDownloadStatus.collectAsState()
    LaunchedEffect(modelDownloadStatus) {
        when (modelDownloadStatus) {
            is ModelDownloadStatus.Failed -> {
                snackbarDisplay.showSnackbar("Failed to download model")
            }
            else -> {}
        }
    }
    var themeDropdownExpanded by remember { mutableStateOf(false) }
    val permissionRequester: PermissionRequester = koinInject()
    val missingPermissions by permissionRequester.missingPermissions.collectAsState()
    val uiContext = rememberUiContext()
    val analyticsBackend: AnalyticsBackend = koinInject()
    val enableExperimentalDevices: EnableExperimentalDevices = koinInject()
    val experimentalDevices by enableExperimentalDevices.enabled.collectAsState()
    // Fork: About and Support web links open in the user's browser. The changelog
    // host does not render inside an embedded WebView, and the help centre is
    // Intercom-backed, so embedding it makes the app's own network traffic include
    // Intercom's endpoints.
    val uriHandler = LocalUriHandler.current
    // Fork: state for reopening the What's-new popup from the About section. The
    // update-triggered auto-show lives in App (WhatsNewDialog); this path is the
    // user deliberately opening the same popup, so it is freely dismissable and
    // stamps the revision as seen on close.
    var showWhatsNewPopup by remember { mutableStateOf(false) }
    if (showWhatsNewPopup) {
        WhatsNewPopup(
            requireExplicitAck = false,
            onClose = {
                coreConfigHolder.update(coreConfig.copy(lastSeenWhatsNewVersion = WHATS_NEW_VERSION))
                showWhatsNewPopup = false
            },
        )
    }
    // Installed catalog models only: a stale previous-engine dir on
    // disk must not make the speech section claim a usable model.
    // Gravel: relies on ModelDownloadService (ModelDownloadManager.android.kt) setting Idle after the install.
    val installedSpeechModels by remember {
        installedModelsFlow(modelManager.modelDownloadStatus) { modelManager.getDownloadedSTTModelSlugs() }
            .flowOn(Dispatchers.Default)
    }.collectAsState(emptyList())
    val hasOfflineModels = installedSpeechModels.isNotEmpty()
    val whisperSupported = remember { isWhisperSupported() }
    // Gravel: the dictation router's own test: the selected model installed, on a CPU that runs it.
    val phoneHasModel = whisperSupported && coreConfig.sttConfig.modelName?.let { it in installedSpeechModels } == true
    val platformSpeechRecognizer: PlatformSpeechRecognizer = koinInject()
    val platformSttAvailable by produceState(false) {
        value = withContext(Dispatchers.Default) { platformSpeechRecognizer.isAvailable() }
    }
    val bootConfigProvider: BootConfigProvider = koinInject()
    val rebbleVoiceAvailable by produceState(false, loggedIn) {
        value = withContext(Dispatchers.Default) {
            loggedIn != null && (bootConfigProvider.getBootConfig()?.config?.voice?.languages?.isNotEmpty() == true)
        }
    }
    val healthSettingsNullable by libPebble.healthSettings.collectAsState(null)
    val healthSettings = healthSettingsNullable ?: return null
    val weatherFetcher: WeatherFetcher = koinInject()
    // Gravel: switching weather on asks first (CoreConfig.weatherAgreed).
    var showWeatherConsent by remember { mutableStateOf(false) }
    if (showWeatherConsent) {
        WeatherConsentDialog(
            title = "Share your location for weather?",
            interval = coreConfig.weatherSyncInterval,
            confirmLabel = "Share and turn on",
            dismissLabel = "Cancel",
            onConfirm = {
                coreConfigHolder.agreeToWeather()
                showWeatherConsent = false
                GlobalScope.launch { weatherFetcher.fetchWeather(this) }
            },
            onDismiss = { showWeatherConsent = false },
        )
    }
    val watches by libPebble.watches.collectAsState(null)
    val watchesCastable = watches ?: return null
    val anyWatchSupportsSettingsSync = remember(watchesCastable) {
        watchesCastable.any {
            it is KnownPebbleDevice && it.capabilities.contains(
                ProtocolCapsFlag.SupportsBlobDbVersion
            )
        }
    }
    val anyWatchSupportsFiveMinHrm = remember(watchesCastable) {
        watchesCastable.any {
            if (it !is KnownPebbleDevice) return@any false
            val fw = FirmwareVersion.from(
                tag = it.runningFwVersion,
                isRecovery = false,
                gitHash = "",
                timestamp = Instant.DISTANT_PAST,
                isDualSlot = false,
                isSlot0 = false,
            ) ?: return@any false
            HRMonitoringInterval.FiveMin.isSupportedBy(fw)
        }
    }
    val watchPrefs = watchPrefs()
    val platformHealthSync: PlatformHealthSync = koinInject()
    val healthSyncTracker: HealthSyncTracker = koinInject()
    val healthPlatformSyncEnabled by healthSyncTracker.enabled.collectAsState()
    val healthIsSyncing by platformHealthSync.syncing.collectAsState()
    var restingHrPermissionMissing by remember { mutableStateOf(false) }
    LaunchedEffect(healthPlatformSyncEnabled) {
        restingHrPermissionMissing =
            healthPlatformSyncEnabled && platformHealthSync.isRestingHeartRatePermissionMissing()
    }
    val notebookTab = rememberNotebookTab()
    val notebookShown = notebookTab?.shown?.collectAsState()?.value == true
    val deepLinks = koinInject<PebbleDeepLinkHandler>()
    val notebookGuideDone = notebookTab?.takeIf { it.supported }?.setupGuide?.collectAsState()?.value?.done == true
    val notebookSettings = notebookTab?.takeIf { it.supported }?.settings?.collectAsState()?.value
    val notebookAutoBackup = notebookTab?.takeIf { it.supported }?.autoBackup?.collectAsState()?.value
    val notebookKeyLocation = notebookTab?.takeIf { it.supported }?.keyLocation?.collectAsState()?.value
    val notebookWatchAppItems = notebookWatchAppSettings(notebookTab, notebookShown, snackbarDisplay)
    val textModels = rememberTextModels()?.takeIf { it.supported }
    val textModelFacts = textModels?.facts?.collectAsState()?.value
    LaunchedEffect(textModels) { textModels?.refresh() }
    var showTriggerWordDialog by rememberSaveable { mutableStateOf(false) }
    if (showTriggerWordDialog) {
        notebookTab?.TriggerWordDialog(onDismiss = { showTriggerWordDialog = false })
    }
    var showPhoneCalendarsDialog by rememberSaveable { mutableStateOf(false) }
    if (showPhoneCalendarsDialog) {
        notebookTab?.PhoneCalendarsDialog(onDismiss = { showPhoneCalendarsDialog = false })
    }
    val calendarAccess by permissionRequester.granted(Permission.Calendar).collectAsState(false)
    fun showPhoneCalendarInNotebook(pickedNone: Boolean) {
        notebookTab?.setPhoneCalendarShown(true)
        if (pickedNone) showPhoneCalendarsDialog = true
    }
    // A refused ask turns the switch off, so the Notebook does not wait on access the user said no to.
    fun askCalendarAccessForNotebook(pickedNone: Boolean) = scope.launch {
        val refused = phoneCalendarRefusalText(uiContext?.let { permissionRequester.requestPermission(Permission.Calendar, it) })
        if (refused == null) {
            showPhoneCalendarInNotebook(pickedNone)
        } else {
            notebookTab?.setPhoneCalendarShown(false)
            snackbarDisplay.showSnackbar(refused)
        }
    }
    // Holds whether nothing is picked yet while the watch question is open.
    var watchCalendarQuestion by rememberSaveable { mutableStateOf<Boolean?>(null) }
    watchCalendarQuestion?.let { pickedNone ->
        AlertDialog(
            onDismissRequest = { watchCalendarQuestion = null },
            title = { Text("Show on your watch too?") },
            text = {
                Text("Allowing calendar access also lets your watch get your calendar events, because Enable Calendar is on. Notebook only turns Enable Calendar off first.")
            },
            confirmButton = {
                TextButton(onClick = {
                    watchCalendarQuestion = null
                    askCalendarAccessForNotebook(pickedNone)
                }) { Text("Also on watch") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { watchCalendarQuestion = null }) { Text("Cancel") }
                    TextButton(onClick = {
                        watchCalendarQuestion = null
                        libPebble.updateConfig(libPebbleConfig.copy(watchConfig = libPebbleConfig.watchConfig.copy(calendarPins = false)))
                        askCalendarAccessForNotebook(pickedNone)
                    }) { Text("Notebook only") }
                }
            },
        )
    }
    fun turnOnPhoneCalendarInNotebook(pickedNone: Boolean) = scope.launch {
        val hasAccess = permissionRequester.hasPermission(Permission.Calendar)
        when (phoneCalendarFirstStep(hasAccess, libPebbleConfig.watchConfig.calendarPins)) {
            PhoneCalendarFirstStep.SHOW -> showPhoneCalendarInNotebook(pickedNone)
            PhoneCalendarFirstStep.ASK_ABOUT_WATCH -> watchCalendarQuestion = pickedNone
            PhoneCalendarFirstStep.ASK_ACCESS -> askCalendarAccessForNotebook(pickedNone)
        }
    }

    val rawSettingsItems = remember(
            libPebbleConfig,
            debugOptionsEnabled,
            missingPermissions,
            updateState,
            coreConfig,
            experimentalDevices,
            loggedIn,
            watchPrefs,
            rebbleVoiceAvailable,
            platformSttAvailable,
            notebookShown,
            notebookSettings,
            notebookAutoBackup,
            calendarAccess,
            textModelFacts,
            notebookGuideDone,
            notebookWatchAppItems,
            hasOfflineModels,
            phoneHasModel,
            anyWatchSupportsFiveMinHrm,
            restingHrPermissionMissing,
        ) {
            listOfNotNull(
                basicSettingsActionItem(
                    title = "App Update Available",
                    description = "Please update the Gravel app!",
                    topLevelType = TopLevelType.Phone,
                    section = Section.About,
                    action = {
                        val update = updateState as? AppUpdateState.UpdateAvailable
                        if (uiContext != null && update != null) {
                            appUpdate.startUpdateFlow(uiContext, update.update)
                        }
                    },
                    badge = when (updateState) {
                        AppUpdateState.NoUpdateAvailable -> null
                        is AppUpdateState.UpdateAvailable -> "1"
                    },
                    show = { updateState is AppUpdateState.UpdateAvailable },
                ),
                navBarNav?.let { nav -> basicSettingsActionItem(
                    title = "Permissions",
                    description = if (missingPermissions.isEmpty()) {
                        "All permissions granted!"
                    } else if (missingPermissions.size == 1) {
                        "${missingPermissions.first()} permission missing!"
                    } else {
                        "${missingPermissions.size} permissions missing!"
                    },
                    topLevelType = TopLevelType.Phone,
                    section = Section.About,
                    action = if (missingPermissions.isNotEmpty()) {
                        {
                            nav.navigateTo(PebbleNavBarRoutes.PermissionsRoute)
                        }
                    } else null,
                    badge = if (missingPermissions.isEmpty() || coreConfig.hidePermissionWarningBadges) null else "${missingPermissions.size}",
                ) },
                SettingsItem(
                    title = "App Version",
                    topLevelType = TopLevelType.Phone,
                    section = Section.About,
                    item = {
                        ListItem(
                            headlineContent = {
                                Text("App Version: ${appVersion.version}")
                            },
                            shadowElevation = ELEVATION,
                        )
                    },
                    isDebugSetting = false,
                ),
                // Fork: opens the fork's own What's-new popup with Gravel's changes
                // (the upstream changelog this item linked to describes upstream
                // releases the fork does not ship). Badged until the current revision
                // has been seen, here or via the update-triggered popup.
                basicSettingsActionItem(
                    title = "What’s new in the app",
                    topLevelType = TopLevelType.Phone,
                    section = Section.About,
                    action = { showWhatsNewPopup = true },
                    badge = if (coreConfig.lastSeenWhatsNewVersion < WHATS_NEW_VERSION) "1" else null,
                ),
                // Fork: external browser (see uriHandler above for why these three
                // items no longer use the in-app WebView).
                basicSettingsActionItem(
                    title = "What’s new in PebbleOS",
                    topLevelType = TopLevelType.Phone,
                    section = Section.About,
                    action = { uriHandler.openUri("https://ndocs.repebble.com/pebbleos-changelog") },
                    actionIcon = Icons.AutoMirrored.Default.Launch,
                ),
                navBarNav?.let { nav ->
                    basicSettingsActionItem(
                        title = "Choose a PebbleOS build",
                        topLevelType = TopLevelType.Phone,
                        section = Section.About,
                        action = { nav.navigateTo(FirmwarePickerRoute()) },
                    )
                },
                // Gravel: the credit CC BY 4.0 asks for, for the built-in town list.
                basicSettingsActionItem(
                    title = "Town list",
                    description = "Town names and positions adapted from GeoNames (geonames.org), under CC BY 4.0. Tap for the license.",
                    topLevelType = TopLevelType.Phone,
                    section = Section.About,
                    action = { uriHandler.openUri("https://creativecommons.org/licenses/by/4.0/") },
                    actionIcon = Icons.AutoMirrored.Default.Launch,
                ),
                // Fork: external browser, keeping the Intercom-backed help centre out
                // of the app's own network traffic.
                basicSettingsActionItem(
                    title = "Getting Started & Troubleshooting",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Support,
                    action = { uriHandler.openUri("https://pbl.zip/in-app-getting-started-and-troubleshooting") },
                    actionIcon = Icons.AutoMirrored.Default.Launch,
                ),
                navBarNav?.let { nav -> basicSettingsActionItem(
                    // Fork: upstream's "New Bug Report". Remote submission
                    // is gone with the Firebase strip (it needed the
                    // bug-reports backend and a Firebase ID token), so the
                    // screen behind this item is the local log export, and
                    // the item says so.
                    title = "Export logs",
                    description = "Save a zip of the app log to attach to an issue. Nothing is sent anywhere.",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Support,
                    action = {
                        nextBugReportContext.nextContext = null
                        nav.navigateTo(
                            CommonRoutes.BugReport(
                                pebble = true,
                            )
                        )
                    },
                ) },
                navBarNav?.let { nav -> basicSettingsActionItem(
                    title = "View My Bug Reports",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Support,
                    action = {
                        nav.navigateTo(CommonRoutes.ViewMyBugReportsRoute)
                    },
                    // Fork: hidden, never removed; the list is served by the
                    // bug-reports backend the fork does not configure.
                    show = { false },
                ) },
                navBarNav?.let { nav -> basicSettingsActionItem(
                    title = "Configure Appstore Sources",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Apps,
                    action = { nav.navigateTo(PebbleNavBarRoutes.AppstoreSettingsRoute()) },
                ) },
                // Fork: entry point to the watchapp/watchface phone-side permission
                // controls (internet + location, global defaults and per-app), the
                // PebbleKit companion toggles and the switch for Network-denied code.
                navBarNav?.let { nav -> basicSettingsActionItem(
                    title = "Watch App Permissions",
                    description = "Control internet, location and companion app access for watchfaces and apps",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Apps,
                    keywords = "internet network location privacy watchface pkjs permission pebblekit companion classic",
                    action = { nav.navigateTo(PebbleNavBarRoutes.WatchappPermissionsRoute) },
                ) },
                basicSettingsDropdownItem(
                    title = "App Theme",
                    topLevelType = TopLevelType.Phone,
                    section = Section.General,
                    keywords = "dark light system",
                    selectedItem = currentTheme,
                    items = CoreAppTheme.entries,
                    onItemSelected = {
                        themeProvider.setTheme(it)
                    },
                    itemText = {
                        stringResource(it.resource)
                    },
                ),
                basicSettingsToggleItem(
                    id = SettingsIds.HealthImperialUnits,
                    title = "Imperial Units",
                    description = "Use miles/feet/inches/lb and Fahrenheit instead of metric units",
                    keywords = "weather health degrees celsius temperature miles",
                    topLevelType = TopLevelType.Phone,
                    section = Section.General,
                    checked = healthSettings.imperialUnits,
                    onCheckChanged = {
                        GlobalScope.launch {
                            libPebble.updateImperialUnits(it)
                            weatherFetcher.fetchWeather(this)
                        }
                    },
                ),
                basicSettingsActionItem(
                    title = "Restore System app positions",
                    description = "Restore system apps to their usual position at the top of the menu",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Apps,
                    action = {
                        libPebble.restoreSystemAppOrder()
                    },
                ),
                basicSettingsDropdownItem(
                    title = "Background Refresh Interval",
                    description = "How often to check for updates, update apps from store, etc",
                    topLevelType = TopLevelType.Phone,
                    section = Section.General,
                    selectedItem = RegularSyncInterval.from(coreConfig.regularSyncInterval),
                    items = RegularSyncInterval.entries,
                    onItemSelected = {
                        coreBackgroundSync.updateFullSyncPeriod(it.period)
                    },
                    itemText = {
                        it.displayName
                    },
                ),
                basicSettingsToggleItem(
                    title = "Enable Index Feed",
                    topLevelType = TopLevelType.Phone,
                    section = Section.General,
                    checked = coreConfig.enableIndex,
                    // Fork: hidden, never removed. The Index feature modules
                    // are unplugged from this build, and this toggle is one
                    // of the set-points that could flip enableIndex on.
                    show = { false },
                    onCheckChanged = {
                        coreConfigHolder.update(
                            coreConfig.copy(
                                enableIndex = it,
                                indexPermissionsConfirmed = if (it) coreConfig.indexPermissionsConfirmed else false,
                            )
                        )
                    },
                ),
                basicSettingsActionItem(
                    title = "Notebook Setup Guide",
                    description = "Go through the Notebook's setup again, with your current choices",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notebook,
                    keywords = "notebook setup guide onboarding",
                    show = { notebookShown && notebookGuideDone },
                    action = {
                        notebookTab?.openSetupGuide()
                        deepLinks.navigateToTab(PebbleNavBarRoutes.NotebookRoute)
                    },
                ),
                basicSettingsToggleItem(
                    title = "Show Notebook Tab",
                    description = "Notes and reminders you record or type",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notebook,
                    keywords = "notebook notes reminders tab",
                    checked = notebookShown,
                    show = { notebookTab?.supported == true },
                    onCheckChanged = { notebookTab?.setShown(it) },
                ),
                notebookSettings?.let { notebook ->
                    basicSettingsToggleItem(
                        title = "Quick Reminder Completion",
                        description = "What you say after your trigger word waits for you to match it to a reminder; nothing is marked done on its own",
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook trigger word completion done finished",
                        checked = notebook.triggerWord != null,
                        onCheckChanged = { on -> if (on) showTriggerWordDialog = true else notebookTab?.turnOffTriggerWord() },
                    )
                },
                notebookSettings?.triggerWord?.let { word ->
                    basicSettingsActionItem(
                        title = "Trigger Word",
                        description = "\"$word\"",
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook trigger word completion",
                        action = { showTriggerWordDialog = true },
                    )
                },
                notebookSettings?.let { notebook ->
                    basicSettingsToggleItem(
                        title = "Interrupt Long Recordings",
                        description = NotebookSettingsText.INTERRUPT_LONG,
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook recording long short interrupt priority order battery",
                        checked = notebook.interruptLongRecordings,
                        onCheckChanged = { notebookTab?.setInterruptLongRecordings(it) },
                    )
                },
                notebookSettings?.let { notebook ->
                    basicSettingsToggleItem(
                        title = "Long Recordings Wait for Power",
                        description = NotebookSettingsText.WAIT_FOR_POWER,
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook recording long charging plugged power battery",
                        checked = notebook.longRecordingsWaitForPower,
                        onCheckChanged = { notebookTab?.setLongRecordingsWaitForPower(it) },
                    )
                },
                notebookSettings?.let { notebook ->
                    basicSettingsDropdownItem(
                        title = "Default Reminder Time",
                        description = NotebookSettingsText.QUICK_REMIND,
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook reminder time default quick",
                        items = NotebookSettingsChoices.withCurrent(NotebookSettingsChoices.quickRemindMinutes, notebook.quickRemindMinutes),
                        selectedItem = notebook.quickRemindMinutes,
                        onItemSelected = { notebookTab?.setQuickRemindMinutes(it) },
                        itemText = { NotebookSettingsChoices.minutesText(it) },
                    )
                },
                notebookSettings?.let { notebook ->
                    basicSettingsDropdownItem(
                        title = "Swipe-Away Snooze",
                        description = "A reminder notification you swipe away comes back after this long, up to ${notebook.swipeSnoozeLimit} times",
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook reminder snooze swipe dismiss",
                        items = NotebookSettingsChoices.withCurrent(NotebookSettingsChoices.swipeSnoozeMinutes, notebook.swipeSnoozeMinutes),
                        selectedItem = notebook.swipeSnoozeMinutes,
                        onItemSelected = { notebookTab?.setSwipeSnoozeMinutes(it) },
                        itemText = { NotebookSettingsChoices.minutesText(it) },
                    )
                },
                notebookSettings?.let { notebook ->
                    basicSettingsDropdownItem(
                        title = "Keep Reminder History",
                        description = "How long past reminders stay on the Notebook calendar",
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook reminder history retention calendar",
                        items = NotebookSettingsChoices.withCurrent(NotebookSettingsChoices.historyRetentionDays, notebook.historyRetentionDays),
                        selectedItem = notebook.historyRetentionDays,
                        onItemSelected = { notebookTab?.setHistoryRetentionDays(it) },
                        itemText = { NotebookSettingsChoices.daysText(it) },
                    )
                },
                notebookAutoBackup?.takeIf { it.known && !it.setUp }?.let {
                    basicSettingsActionItem(
                        title = "Automatic Backups",
                        description = NotebookSettingsText.AUTO_BACKUPS,
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook backup automatic recovery key folder",
                        action = { notebookTab?.setUpAutoBackup() },
                    )
                },
                notebookAutoBackup?.takeIf { it.setUp }?.let { auto ->
                    basicSettingsToggleItem(
                        title = "Automatic Backups",
                        description = auto.status,
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook backup automatic recovery key folder",
                        checked = auto.enabled,
                        onCheckChanged = { notebookTab?.setAutoBackupEnabled(it) },
                    )
                },
                notebookAutoBackup?.takeIf { it.setUpAgain }?.let {
                    basicSettingsActionItem(
                        title = "Set Up Automatic Backups Again",
                        description = NotebookSettingsText.SET_UP_AGAIN,
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook backup automatic recovery key setup again damaged",
                        action = { notebookTab?.setUpAutoBackupAgain() },
                    )
                },
                notebookAutoBackup?.takeIf { it.setUp && it.enabled }?.let { auto ->
                    basicSettingsActionItem(
                        title = "Back Up Now",
                        description = "Write a new automatic backup now, even if nothing changed",
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook backup automatic now",
                        action = { if (!auto.running) notebookTab?.backUpNow() },
                    )
                },
                notebookAutoBackup?.takeIf { it.setUp }?.let { auto ->
                    basicSettingsActionItem(
                        title = "Recovery Key",
                        description = auto.keyStatus,
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook backup automatic recovery key check",
                        action = { notebookTab?.checkRecoveryKey() },
                    )
                },
                notebookAutoBackup?.takeIf { it.setUp }?.let { auto ->
                    basicSettingsActionItem(
                        title = "Backup Folder",
                        description = auto.folderName ?: "Change where automatic backups go",
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook backup automatic folder change",
                        action = { notebookTab?.changeBackupFolder() },
                    )
                },
                notebookSettings?.let {
                    basicSettingsActionItem(
                        title = "Back Up Notebook",
                        description = "Save your notes, reminders and waiting recordings to a password-protected file you choose",
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook backup export save encrypted",
                        action = { notebookTab?.startBackup() },
                    )
                },
                notebookSettings?.let {
                    basicSettingsActionItem(
                        title = "Restore From Backup",
                        description = "Merge a backup file's notes, reminders and recordings into this phone's Notebook",
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook backup restore import",
                        action = { notebookTab?.startRestore() },
                    )
                },
                notebookSettings?.let {
                    basicSettingsActionItem(
                        title = "Check a Backup",
                        description = "See whether a backup file opens with its password and what it holds, without restoring it",
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook backup check verify",
                        action = { notebookTab?.startBackupCheck() },
                    )
                },
                notebookKeyLocation?.let { location ->
                    basicSettingsActionItem(
                        title = "Notebook Key",
                        description = location,
                        topLevelType = TopLevelType.Phone,
                        section = Section.Notebook,
                        keywords = "notebook key encryption strongbox secure hardware",
                    )
                },
                basicSettingsToggleItem(
                    title = "Foreground Service",
                    description = "Show foreground service notification to keep app alive in background",
                    topLevelType = TopLevelType.Phone,
                    section = Section.General,
                    checked = coreConfig.androidForegroundServiceForWatchConnectionV2,
                    onCheckChanged = {
                        coreConfigHolder.update(
                            coreConfig.copy(
                                androidForegroundServiceForWatchConnectionV2 = it,
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsForegroundService() },
                ),
                basicSettingsToggleItem(
                    title = "Watch fully charged",
                    description = "Notify on this phone when a watch finishes charging",
                    topLevelType = TopLevelType.Phone,
                    section = Section.General,
                    checked = coreConfig.notifyWatchFullyCharged,
                    onCheckChanged = {
                        coreConfigHolder.update(
                            coreConfig.copy(
                                notifyWatchFullyCharged = it
                            )
                        )
                    },
                ),
                navBarNav?.let { nav -> basicSettingsActionItem(
                    title = "Quick replies",
                    description = "Preset messages for notification replies on the watch (canned messages)",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notifications,
                    action = {
                        nav.navigateTo(PebbleNavBarRoutes.CannedRepliesRoute)
                    },
                    show = { pebbleFeatures.supportsNotificationFiltering() },
                ) },
                basicSettingsToggleItem(
                    title = "Always send notifications",
                    description = "Send notifications to the watch even when the phone screen is on",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notifications,
                    checked = libPebbleConfig.notificationConfig.alwaysSendNotifications,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                notificationConfig = libPebbleConfig.notificationConfig.copy(
                                    alwaysSendNotifications = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsNotificationFiltering() },
                ),
                basicSettingsToggleItem(
                    title = "Respect Phone Do Not Disturb",
                    description = "Notifications won't be sent to watch if phone is in Do Not Disturb mode (unless configured for that app/person in phone settings)",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notifications,
                    checked = libPebbleConfig.notificationConfig.respectDoNotDisturb,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                notificationConfig = libPebbleConfig.notificationConfig.copy(
                                    respectDoNotDisturb = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsNotificationFiltering() },
                ),
                basicSettingsToggleItem(
                    title = "Mute phone notification effects",
                    description = "Mutes the phone's own notification vibration/sound while the watch is connected",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notifications,
                    checked = libPebbleConfig.notificationConfig.mutePhoneNotificationSoundsWhenConnected,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                notificationConfig = libPebbleConfig.notificationConfig.copy(
                                    mutePhoneNotificationSoundsWhenConnected = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsNotificationHints() },
                ),
                basicSettingsToggleItem(
                    title = "Mute phone call effects",
                    description = "Mutes the phone's own call vibration/sound while the watch is connected",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notifications,
                    checked = libPebbleConfig.notificationConfig.mutePhoneCallSoundsWhenConnected,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                notificationConfig = libPebbleConfig.notificationConfig.copy(
                                    mutePhoneCallSoundsWhenConnected = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsNotificationHints() },
                ),
                SettingsItem(
                    title = "Vibration Pattern",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notifications,
                    show = { pebbleFeatures.supportsVibePatterns() },
                    item = {
                        SelectVibePatternOrNone(
                            currentPattern = libPebbleConfig.notificationConfig.overrideDefaultVibePattern,
                            onChangePattern = { pattern ->
                                libPebble.updateConfig(
                                    libPebbleConfig.copy(
                                        notificationConfig = libPebbleConfig.notificationConfig.copy(
                                            overrideDefaultVibePattern = pattern?.name
                                        )
                                    )
                                )
                            },
                            subtext = "Override the default on the watch",
                        )
                    },
                    isDebugSetting = false,
                ),
                basicSettingsToggleItem(
                    title = "Use vibration patterns from OS",
                    description = "If there is a vibration pattern defined by the app which created a notification, use it on the watch (unless overridden)",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notifications,
                    checked = libPebbleConfig.notificationConfig.useAndroidVibePatterns,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                notificationConfig = libPebbleConfig.notificationConfig.copy(
                                    useAndroidVibePatterns = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsVibePatterns() },
                ),
                basicSettingsToggleItem(
                    title = "Send notification images",
                    description = "Show photos sent in messages on the watch. Can also be turned off per app on the Notifications tab.",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notifications,
                    checked = libPebbleConfig.notificationConfig.sendNotificationImages,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                notificationConfig = libPebbleConfig.notificationConfig.copy(
                                    sendNotificationImages = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsNotificationImages() },
                ),
                basicSettingsToggleItem(
                    title = "Send local-only notifications to watch",
                    description = "Android recommends not forwarding notifications marked as local-only to external devices - check to override this",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notifications,
                    checked = libPebbleConfig.notificationConfig.sendLocalOnlyNotifications,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                notificationConfig = libPebbleConfig.notificationConfig.copy(
                                    sendLocalOnlyNotifications = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsNotificationFiltering() },
                ),
                basicSettingsToggleItem(
                    title = "Enable showsUserInterface actions",
                    description = "Include notification actions which are marked as opening a user interface on the phone",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notifications,
                    checked = libPebbleConfig.notificationConfig.addShowsUserInterfaceActions,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                notificationConfig = libPebbleConfig.notificationConfig.copy(
                                    addShowsUserInterfaceActions = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsNotificationFiltering() },
                ),
                basicSettingsNumberItem(
                    title = "Store notifications for",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notifications,
                    description = "How long notifications are stored for. This enabled better deduplicating, and powers the notification history view",
                    value = libPebbleConfig.notificationConfig.storeNotifiationsForDays.toLong(),
                    onValueChange = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                notificationConfig = libPebbleConfig.notificationConfig.copy(
                                    storeNotifiationsForDays = it.toInt()
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsNotificationFiltering() },
                    min = 0,
                    max = 7,
                    unit = "Days"
                ),
                basicSettingsToggleItem(
                    title = "Store disabled notifications",
                    description = "Store notifications from disabled apps/channels, to allow viewing them in history",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Notifications,
                    checked = libPebbleConfig.notificationConfig.storeDisabledNotifications,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                notificationConfig = libPebbleConfig.notificationConfig.copy(
                                    storeDisabledNotifications = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsNotificationFiltering() },
                ),
                basicSettingsToggleItem(
                    title = "Show legacy watches in BLE scan",
                    description = "Allow Aplite/Basalt/Chalk watches to appear in BLE scan results. By default these only show via the Bluetooth Classic scan option.",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Connectivity,
                    checked = libPebbleConfig.watchConfig.allowLegacyWatchesInBleScan,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                watchConfig = libPebbleConfig.watchConfig.copy(
                                    allowLegacyWatchesInBleScan = it
                                )
                            )
                        )
                    },
                    isDebugSetting = true,
                    show = { pebbleFeatures.supportsBtClassic() },
                ),
                basicSettingsToggleItem(
                    title = "Disable Companion Device Manager",
                    description = "Don't use Android's Companion Device Manager to connect. Only use this option if the app crashes every time you press 'connect' and you cannot get past this step. This will disable certain features (including Notification Channels), and certain permissions will need to be granted manually.",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Connectivity,
                    checked = coreConfig.disableCompanionDeviceManager,
                    onCheckChanged = {
                        coreConfigHolder.update(
                            coreConfig.copy(
                                disableCompanionDeviceManager = it,
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsCompanionDeviceManager() },
                ),

                basicSettingsToggleItem(
                    title = "Ignore Missing PRF",
                    description = "Ignore missing PRF when connecting to development watches",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Connectivity,
                    checked = libPebbleConfig.watchConfig.ignoreMissingPrf,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                watchConfig = libPebbleConfig.watchConfig.copy(
                                    ignoreMissingPrf = it
                                )
                            )
                        )
                    },
                    isDebugSetting = true,
                ),
                basicSettingsToggleItem(
                    title = "Use reversed PPoG",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Connectivity,
                    checked = libPebbleConfig.bleConfig.legacyReversedPPoG,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                bleConfig = libPebbleConfig.bleConfig.copy(
                                    legacyReversedPPoG = it
                                )
                            )
                        )
                    },
                    show = { false },
                ),
                basicSettingsToggleItem(
                    title = "Enable Calendar",
                    description = "Show calendar pins on timeline",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Calendar,
                    checked = libPebbleConfig.watchConfig.calendarPins,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                watchConfig = libPebbleConfig.watchConfig.copy(
                                    calendarPins = it
                                )
                            )
                        )
                    },
                ),
                basicSettingsToggleItem(
                    title = "Calendar Reminders",
                    description = "Alerts before calendar events",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Calendar,
                    checked = libPebbleConfig.watchConfig.calendarReminders,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                watchConfig = libPebbleConfig.watchConfig.copy(
                                    calendarReminders = it
                                )
                            )
                        )
                    },
                    show = { libPebbleConfig.watchConfig.calendarPins },
                ),
                SettingsItem(
                    title = "Reminder Vibration Pattern",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Calendar,
                    show = {
                        libPebbleConfig.watchConfig.calendarPins &&
                                libPebbleConfig.watchConfig.calendarReminders &&
                                pebbleFeatures.supportsVibePatterns()
                    },
                    item = {
                        SelectVibePatternOrNone(
                            currentPattern = libPebbleConfig.watchConfig.overrideCalendarVibePattern,
                            onChangePattern = { pattern ->
                                libPebble.updateConfig(
                                    libPebbleConfig.copy(
                                        watchConfig = libPebbleConfig.watchConfig.copy(
                                            overrideCalendarVibePattern = pattern?.name
                                        )
                                    )
                                )
                            },
                            subtext = "Override the default on the watch",
                            title = "Reminder Vibration Pattern",
                        )
                    },
                    isDebugSetting = false,
                ),
                basicSettingsToggleItem(
                    title = "Declined Events",
                    description = "Display declined calendar events",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Calendar,
                    checked = libPebbleConfig.watchConfig.calendarShowDeclinedEvents,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                watchConfig = libPebbleConfig.watchConfig.copy(
                                    calendarShowDeclinedEvents = it
                                )
                            )
                        )
                    },
                    show = { libPebbleConfig.watchConfig.calendarPins },
                ),
                navBarNav?.let { nav -> basicSettingsActionItem(
                    title = "Calendars",
                    description = "Configure which calendars to display on the watch",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Calendar,
                    action = {
                        nav.navigateTo(PebbleNavBarRoutes.CalendarsRoute)
                    },
                    show = { libPebbleConfig.watchConfig.calendarPins },
                ) },
                notebookSettings?.let { notebook ->
                    basicSettingsToggleItem(
                        title = "Show in Notebook",
                        description = "Your phone's calendar events on the Notebook's Calendar, next to your reminders",
                        topLevelType = TopLevelType.Phone,
                        section = Section.Calendar,
                        keywords = "notebook phone calendar events",
                        // On only with access, so a tap asks again after access was taken away.
                        checked = notebook.phoneCalendarShown && calendarAccess,
                        onCheckChanged = { on ->
                            if (on) turnOnPhoneCalendarInNotebook(pickedNone = notebook.phoneCalendars.isEmpty())
                            else notebookTab?.setPhoneCalendarShown(false)
                        },
                    )
                },
                notebookSettings?.takeIf { it.phoneCalendarShown && calendarAccess }?.let {
                    basicSettingsActionItem(
                        title = "Calendars in Notebook",
                        description = "Configure which of your phone's calendars the Notebook shows",
                        topLevelType = TopLevelType.Phone,
                        section = Section.Calendar,
                        keywords = "notebook phone calendars",
                        action = { showPhoneCalendarsDialog = true },
                    )
                },
                basicSettingsToggleItem(
                    id = EnableHealthTracking,
                    title = "Enable Health Tracking",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    checked = healthSettings.trackingEnabled,
                    onCheckChanged = {
                        libPebble.updateHealthSettings(
                            healthSettings.copy(
                                trackingEnabled = it
                            )
                        )
                    },
                ),
                basicSettingsToggleItem(
                    id = SettingsIds.HrmEnabled,
                    title = "Heart Rate Monitor",
                    description = "Allow the watch to measure heart rate",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    checked = healthSettings.hrmEnabled,
                    show = { healthSettings.trackingEnabled },
                    onCheckChanged = {
                        libPebble.updateHealthSettings(
                            healthSettings.copy(hrmEnabled = it)
                        )
                    },
                ),
                basicSettingsDropdownItem(
                    id = SettingsIds.HrmMeasurementInterval,
                    title = "Background Sampling",
                    description = "How often the watch checks your heart rate when you're not in a workout. This can have an impact on battery life.",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    selectedItem = healthSettings.hrmMeasurementInterval,
                    items = HRMonitoringInterval.entries.filter {
                        it != HRMonitoringInterval.FiveMin || anyWatchSupportsFiveMinHrm
                    },
                    onItemSelected = {
                        libPebble.updateHealthSettings(
                            healthSettings.copy(hrmMeasurementInterval = it)
                        )
                    },
                    itemText = {
                        when (it) {
                            HRMonitoringInterval.FiveMin -> "Every 5 minutes"
                            HRMonitoringInterval.TenMin -> "Every 10 minutes"
                            HRMonitoringInterval.ThirtyMin -> "Every 30 minutes"
                            HRMonitoringInterval.OneHour -> "Every hour"
                            HRMonitoringInterval.Disabled -> "Off"
                        }
                    },
                    show = { healthSettings.trackingEnabled && healthSettings.hrmEnabled },
                ),
                basicSettingsToggleItem(
                    id = SettingsIds.HrmActivityTracking,
                    title = "HR During Activities",
                    description = "Continuously track heart rate during detected walks and runs. This can have an impact on battery life.",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    checked = healthSettings.hrmActivityTrackingEnabled,
                    show = { healthSettings.trackingEnabled && healthSettings.hrmEnabled },
                    onCheckChanged = {
                        libPebble.updateHealthSettings(
                            healthSettings.copy(hrmActivityTrackingEnabled = it)
                        )
                    },
                ),
                basicSettingsToggleItem(
                    id = EnableActivityInsights,
                    title = "Activity Insights",
                    description = "Receive notifications with insights about your activity",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    checked = healthSettings.activityInsightsEnabled,
                    show = { healthSettings.trackingEnabled },
                    onCheckChanged = {
                        libPebble.updateHealthSettings(
                            healthSettings.copy(
                                activityInsightsEnabled = it
                            )
                        )
                    },
                ),
                basicSettingsToggleItem(
                    id = EnableSleepInsights,
                    title = "Sleep Insights",
                    description = "Receive notifications with insights about your sleep",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    checked = healthSettings.sleepInsightsEnabled,
                    show = { healthSettings.trackingEnabled },
                    onCheckChanged = {
                        libPebble.updateHealthSettings(
                            healthSettings.copy(
                                sleepInsightsEnabled = it
                            )
                        )
                    },
                ),
                basicSettingsNumberFieldItem(
                    id = SettingsIds.HealthHeight,
                    title = "Height",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    description = "Used for accurate calorie and distance estimates",
                    value = if (healthSettings.imperialUnits) (healthSettings.heightMm / 25.4).roundToLong()
                            else (healthSettings.heightMm / 10).toLong(),
                    onValueChange = { v ->
                        val mm = if (healthSettings.imperialUnits) (v * 25.4).roundToLong().toShort()
                                 else (v * 10).toShort()
                        libPebble.updateHealthSettings(healthSettings.copy(heightMm = mm))
                    },
                    show = { healthSettings.trackingEnabled },
                    min = if (healthSettings.imperialUnits) 39 else 100,
                    max = if (healthSettings.imperialUnits) 87 else 220,
                    unit = if (healthSettings.imperialUnits) "in" else "cm",
                    valueFormatter = if (healthSettings.imperialUnits) {
                        { v -> "${v / 12}' ${v % 12}\"" }
                    } else null,
                ),
                basicSettingsNumberFieldItem(
                    id = SettingsIds.HealthWeight,
                    title = "Weight",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    description = "Used for accurate calorie estimates",
                    value = if (healthSettings.imperialUnits) (healthSettings.weightDag / 45.359).roundToLong()
                            else (healthSettings.weightDag / 100).toLong(),
                    onValueChange = { v ->
                        val dag = if (healthSettings.imperialUnits) (v * 45.359).roundToLong().toShort()
                                  else (v * 100).toShort()
                        libPebble.updateHealthSettings(healthSettings.copy(weightDag = dag))
                    },
                    show = { healthSettings.trackingEnabled },
                    min = if (healthSettings.imperialUnits) 66 else 30,
                    max = if (healthSettings.imperialUnits) 441 else 200,
                    unit = if (healthSettings.imperialUnits) "lb" else "kg",
                ),
                basicSettingsNumberFieldItem(
                    id = SettingsIds.HealthAge,
                    title = "Age",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    description = "Used for heart-rate zone calculations",
                    value = healthSettings.ageYears.toLong(),
                    onValueChange = {
                        libPebble.updateHealthSettings(
                            healthSettings.copy(ageYears = it.toInt())
                        )
                    },
                    show = { healthSettings.trackingEnabled },
                    min = 1,
                    max = 120,
                    unit = "years",
                ),
                basicSettingsDropdownItem(
                    id = SettingsIds.HealthGenderId,
                    title = "Gender",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    selectedItem = healthSettings.gender,
                    items = HealthGender.entries,
                    onItemSelected = {
                        libPebble.updateHealthSettings(
                            healthSettings.copy(gender = it)
                        )
                    },
                    itemText = { it.name },
                    show = { healthSettings.trackingEnabled },
                ),
                basicSettingsToggleItem(
                    id = EnableHealthPlatformSync,
                    title = if (platform == Platform.IOS) "Sync to Apple Health" else "Sync to Health Connect",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    checked = healthPlatformSyncEnabled,
                    description = "Write steps, heart rate, sleep, and workouts to your phone's health platform",
                    show = { healthSettings.trackingEnabled && platformHealthSync.isAvailable() },
                    onCheckChanged = { enabled ->
                        scope.launch {
                            if (enabled) {
                                val granted = platformHealthSync.requestPermissions()
                                if (!granted) {
                                    logger.w { "Health platform permissions not granted" }
                                    return@launch
                                }
                                restingHrPermissionMissing =
                                    platformHealthSync.isRestingHeartRatePermissionMissing()
                            } else {
                                healthSyncTracker.setEnabled(false)
                            }
                        }
                    },
                ),
                basicSettingsActionItem(
                    title = "Sync Now",
                    description = if (healthIsSyncing) "Syncing..." else "Sync Pebble health data to phone",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    show = { healthPlatformSyncEnabled },
                    action = if (healthIsSyncing) {
                        null
                    } else {
                        {
                            scope.launch {
                                platformHealthSync.sync()
                            }
                        }
                    },
                ),
                basicSettingsActionItem(
                    title = "Sync resting heart rate",
                    description = "Allow writing the nightly resting heart rate from the Health tab",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    show = { healthPlatformSyncEnabled && restingHrPermissionMissing },
                    action = {
                        scope.launch {
                            platformHealthSync.requestRestingHeartRatePermission()
                            restingHrPermissionMissing =
                                platformHealthSync.isRestingHeartRatePermissionMissing()
                        }
                    },
                ),
                basicSettingsActionItem(
                    title = "Open Google Fit",
                    description = "View your synced health data in Google Fit",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    show = { healthPlatformSyncEnabled && platform == Platform.Android },
                    action = {
                        openGoogleFitApp(uiContext)
                    },
                ),
                basicSettingsToggleItem(
                    title = "Show Health Tab",
                    description = "Show Health instead of Notifications in the bottom bar",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    checked = coreConfig.preferHealthTab,
                    show = {
                        WatchHomeNavTab.displacedTabs(
                            coreConfig.enableIndex, healthSettings.trackingEnabled, coreConfig.preferHealthTab, notebookShown,
                        ).isNotEmpty()
                    },
                    onCheckChanged = {
                        coreConfigHolder.update(coreConfig.copy(preferHealthTab = it))
                    },
                ),
                basicSettingsActionItem(
                    title = "View debug stats",
                    description = "Health statistics and averages",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    keywords = "health steps sleep stats debug",
                    action = {
                        showHealthStatsDialog = true
                    },
                    show = { debugOptionsEnabled },
                ),
                basicSettingsActionItem(
                    title = "Populate fake health data",
                    description = "Warning: this will wipe all existing health data!",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Health,
                    keywords = "health debug fake data populate",
                    action = {
                        showFakeHealthDataDialog.value = true
                    },
                    show = { debugOptionsEnabled },
                ),
                basicSettingsToggleItem(
                    title = "Enable Weather",
                    description = "Forecasts for your weather locations from Core Devices' weather server",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Weather,
                    checked = coreConfig.weatherOn,
                    onCheckChanged = {
                        if (it) {
                            showWeatherConsent = true
                        } else {
                            coreConfigHolder.update(coreConfigHolder.config.value.withWeatherOff())
                            GlobalScope.launch { weatherFetcher.fetchWeather(this) }
                        }
                    },
                ),
                basicSettingsDropdownItem(
                    title = "Weather Refresh Interval",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Weather,
                    selectedItem = WeatherSyncInterval.from(coreConfig.weatherSyncInterval),
                    items = WeatherSyncInterval.entries,
                    onItemSelected = {
                        coreBackgroundSync.updateWeatherSyncPeriod(it.period)
                    },
                    itemText = {
                        it.displayName
                    },
                    show = { coreConfig.weatherOn }
                ),
                basicSettingsToggleItem(
                    title = "Weather Pins",
                    description = "Add weather pins to timeline",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Weather,
                    checked = coreConfig.weatherPinsV2,
                    onCheckChanged = {
                        coreConfigHolder.update(
                            coreConfig.copy(
                                weatherPinsV2 = it,
                            )
                        )
                        GlobalScope.launch { weatherFetcher.fetchWeather(this) }
                    },
                    show = { coreConfig.weatherOn }
                ),
                navBarNav?.let { nav -> basicSettingsActionItem(
                    title = "Locations",
                    description = "Configure weather locations",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Weather,
                    action = {
                        nav.navigateTo(PebbleNavBarRoutes.WeatherRoute)
                    },
                    // Gravel: viewable while weather is off, so the places it would send can be checked first.
                    show = { true }
                ) },
                basicSettingsToggleItem(
                    title = "Use LAN developer connection",
                    description = "Allow connecting to developer connection over LAN, this is not secure and should only be used on trusted networks",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Connectivity,
                    checked = libPebbleConfig.watchConfig.lanDevConnection,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                watchConfig = libPebbleConfig.watchConfig.copy(
                                    lanDevConnection = it
                                )
                            )
                        )
                    },
                ),
                basicSettingsToggleItem(
                    title = "Show debug options",
                    description = "Show some extra debug options around the app - not useful for most users (contains some options which might break your watch)",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Debug,
                    checked = debugOptionsEnabled,
                    onCheckChanged = {
                        settings.set(SHOW_DEBUG_OPTIONS_SETTINGS_KEY, it)
                        debugOptionsEnabled = it
                    },
                ),
                basicSettingsToggleItem(
                    title = "PKJS Debugger",
                    description = "Allow connection via the ${if (platform == Platform.Android) "Chrome" else "Safari"} remote inspector to debug PKJS apps. Restart watchapp after changing.",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Debug,
                    checked = libPebbleConfig.watchConfig.pkjsInspectable,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                watchConfig = libPebbleConfig.watchConfig.copy(
                                    pkjsInspectable = it
                                )
                            )
                        )
                    },
                    isDebugSetting = true,
                ),
                basicSettingsToggleItem(
                    title = "Watch settings sync",
                    description = "Only for debugging - disables syncing settings with watch when disabled",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Debug,
                    checked = libPebbleConfig.watchConfig.enableWatchSettingsSync,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                watchConfig = libPebbleConfig.watchConfig.copy(
                                    enableWatchSettingsSync = it
                                )
                            )
                        )
                    },
                    isDebugSetting = true,
                ),
                basicSettingsToggleItem(
                    title = "Use Core OTA service",
                    description = "No effect in Gravel builds, which set no Core Devices OTA endpoint. With one set, Core watch firmware checks use it and fall back to the PebbleOS GitHub releases when it fails.",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Debug,
                    checked = coreConfig.useEngDashOta,
                    onCheckChanged = {
                        coreConfigHolder.update(
                            coreConfig.copy(
                                useEngDashOta = it,
                            )
                        )
                    },
                    isDebugSetting = true,
                ),
                navBarNav?.let { nav -> basicSettingsActionItem(
                    title = "Speech Recognition",
                    keywords = "whisper stt speech recognition dictation",
                    topLevelType = TopLevelType.Phone,
                    section = Section.AI,
                    action = {
                        nav.navigateTo(
                            PebbleNavBarRoutes.WatchSettingsCategoryRoute(
                                section = Section.Speech.name,
                                topLevelType = TopLevelType.Phone.name,
                            )
                        )
                    },
                ) },
                navBarNav?.let { nav -> textModelFacts?.let { facts -> basicSettingsActionItem(
                    title = "LLM",
                    description = textModelsSummary(facts),
                    keywords = "llm text model notebook qwen",
                    topLevelType = TopLevelType.Phone,
                    section = Section.AI,
                    action = { nav.navigateTo(PebbleNavBarRoutes.TextModelsRoute) },
                ) } },
                basicSettingsDropdownItem(
                    id = OfflineSpeechRecognition,
                    title = "Offline Speech Recognition",
                    keywords = "whisper stt speech recognition offline rebble",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Speech,
                    items = CactusSTTMode.entries.filter { mode ->
                        when (mode) {
                            CactusSTTMode.RebbleOnly,
                            CactusSTTMode.RebbleFirst,
                            CactusSTTMode.RebbleFallback -> rebbleVoiceAvailable
                            CactusSTTMode.PlatformOnly -> platformSttAvailable
                            // Fork: the remote modes run against the user's
                            // self-hosted server, so they appear once one is
                            // configured; the Core cloud they were built for
                            // needs a sign-in this build removed.
                            CactusSTTMode.RemoteOnly,
                            CactusSTTMode.RemoteFirst,
                            CactusSTTMode.LocalFirst -> serverConfigured
                            else -> true
                        }
                    },
                    selectedItem = coreConfig.sttConfig.mode,
                    onItemSelected = {
                        val isRebble = it == CactusSTTMode.RebbleOnly ||
                                it == CactusSTTMode.RebbleFirst ||
                                it == CactusSTTMode.RebbleFallback
                        val isPlatform = it == CactusSTTMode.PlatformOnly
                        val needsLocal = it == CactusSTTMode.LocalOnly ||
                                it == CactusSTTMode.LocalFirst ||
                                it == CactusSTTMode.RebbleFirst ||
                                it == CactusSTTMode.RebbleFallback
                        if (isRebble && !rebbleVoiceAvailable) {
                            snackbarDisplay.showSnackbar("Rebble speech recognition requires a Rebble subscription")
                            showSignInDialog = true
                        } else if (isPlatform && !platformSttAvailable) {
                            snackbarDisplay.showSnackbar("This device doesn't support system speech recognition")
                        } else if (it != CactusSTTMode.RemoteOnly && !isPlatform && !whisperSupported) {
                            snackbarDisplay.showSnackbar("This device doesn't support local speech recognition")
                        } else if (it != CactusSTTMode.LocalOnly && !isPlatform && !isRebble && !serverConfigured && coreUser == null) {
                            snackbarDisplay.showSnackbar("You need to be signed in to use cloud speech recognition")
                            showSignInDialog = true
                        } else if (needsLocal && !hasOfflineModels) {
                            pendingSTTModeDialog = it
                        } else {
                            coreConfigHolder.update(
                                coreConfig.copy(
                                    sttConfig = coreConfig.sttConfig.copy(
                                        mode = it
                                    )
                                )
                            )
                            if (isPlatform && uiContext != null) {
                                scope.launch {
                                    permissionRequester.requestPermission(
                                        Permission.SpeechRecognizer,
                                        uiContext,
                                    )
                                }
                            }
                        }
                    },
                    itemText = { mode ->
                        when (mode) {
                            CactusSTTMode.RemoteOnly -> "Server Only"
                            CactusSTTMode.RemoteFirst -> "Server (with Local Fallback)"
                            CactusSTTMode.LocalOnly -> "Local Only"
                            CactusSTTMode.LocalFirst -> "Local (with Server Fallback)"
                            CactusSTTMode.RebbleOnly -> "Rebble Only"
                            CactusSTTMode.RebbleFirst -> "Rebble (with Local Fallback)"
                            CactusSTTMode.RebbleFallback -> "Local (with Rebble Fallback)"
                            CactusSTTMode.PlatformOnly -> "System (On-Device)"
                        }
                    },
                    extraSupportingContent = {
                        (modelDownloadState as? ModelDownloadStatus.Downloading)?.let { state ->
                            Column {
                                Text(
                                    text = "Downloading in the background...",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                state.progress?.let { progress ->
                                    CoreLinearProgressIndicator(
                                        progress = { progress },
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                                    )
                                } ?: CoreLinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                                )
                            }
                        }
                    },
                ),
                // Fork, debug builds only: the dictation test hook toggles.
                *forkDictationDebugItems(coreConfig, coreConfigHolder).toTypedArray(),
                navBarNav?.let { nav -> basicSettingsActionItem(
                    title = "Manage Offline Models",
                    description = offlineAccuracyNote(coreConfig.sttConfig.mode, serverConfigured, rebbleVoiceAvailable),
                    keywords = "whisper stt speech recognition offline",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Speech,
                    show = {
                        coreConfig.sttConfig.mode !in setOf(
                            CactusSTTMode.RemoteOnly,
                            CactusSTTMode.RebbleOnly,
                            CactusSTTMode.PlatformOnly,
                        ) || hasOfflineModels
                    },
                    action = {
                        nav.navigateTo(PebbleNavBarRoutes.OfflineModelsRoute)
                    },
                ) },
                basicSettingsActionItem(
                    title = "Self-hosted Server",
                    description = coreConfig.sttConfig.serverUrl?.let { serverHostPort(it) ?: "Invalid URL" } ?: "Not set",
                    keywords = "server self-hosted whisper stt speech recognition remote https",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Speech,
                    action = { showServerDialog = true },
                ),
                basicSettingsToggleItem(
                    title = "Use the Server on Mobile Data",
                    description = serverOnMobileDataNote(coreConfig.sttConfig.mode, phoneHasModel),
                    keywords = "server self-hosted mobile data cellular metered wifi",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Speech,
                    checked = coreConfig.sttConfig.serverOnMobileData,
                    onCheckChanged = {
                        coreConfigHolder.update(
                            coreConfig.copy(sttConfig = coreConfig.sttConfig.copy(serverOnMobileData = it)),
                        )
                    },
                    show = { serverConfigured && serverOnMobileDataNote(coreConfig.sttConfig.mode, phoneHasModel) != null },
                ),
                basicSettingsToggleItem(
                    title = "Flaky Network Mode",
                    description = FLAKY_NETWORK_MODE_NOTE,
                    keywords = "server self-hosted flaky network connection watch dictation phone notebook ring",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Speech,
                    checked = coreConfig.sttConfig.flakyNetworkMode,
                    onCheckChanged = {
                        coreConfigHolder.update(
                            coreConfig.copy(sttConfig = coreConfig.sttConfig.copy(flakyNetworkMode = it)),
                        )
                    },
                    show = { serverConfigured && showsFlakyNetworkMode(coreConfig.sttConfig.mode, phoneHasModel) },
                ),
                basicSettingsActionItem(
                    title = "Spoken Language",
                    description = coreConfig.sttConfig.spokenLanguage
                        ?.let { code -> SpokenLanguageOptions.firstOrNull { it.first == code }?.second ?: code }
                        ?: "Automatic",
                    keywords = "language stt speech recognition locale iso",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Speech,
                    action = { showSpokenLanguageDialog = true },
                ),
                basicSettingsToggleItem(
                    title = "Ignore other Pebble apps",
                    description = "Allow connection even when there are other Pebble apps installed on this phone. Warning: this will likely make the connection unreliable if you are using BLE! We don't recommend enabling this",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Connectivity,
                    checked = coreConfig.ignoreOtherPebbleApps,
                    onCheckChanged = {
                        coreConfigHolder.update(
                            coreConfig.copy(
                                ignoreOtherPebbleApps = !coreConfig.ignoreOtherPebbleApps,
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsDetectingOtherPebbleApps() },
                ),
                basicSettingsToggleItem(
                    title = "Show notifications in phone logs",
                    description = "Notification logging, to diagnose processing/deduplication issues (does not include any content/app name/personal information unless separately enabled below)",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Diagnostics,
                    checked = libPebbleConfig.notificationConfig.dumpNotificationContent,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                notificationConfig = libPebbleConfig.notificationConfig.copy(
                                    dumpNotificationContent = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsNotificationLogging() },
                ),
                basicSettingsToggleItem(
                    title = "Show sensitive content in phone logs",
                    description = "Include unredacted personal information (notification content, calendar events, app names, etc) in logs",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Diagnostics,
                    checked = !libPebbleConfig.notificationConfig.obfuscateContent,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                notificationConfig = libPebbleConfig.notificationConfig.copy(
                                    obfuscateContent = !it
                                )
                            )
                        )
                        coreConfigHolder.update(
                            coreConfig.copy(
                                obfuscateSensitiveLogs = !it
                            )
                        )
                    },
                ),
                basicSettingsToggleItem(
                    title = "Verbose connection logging",
                    description = "Detailed connectivity state machine logging (please don't enable this unless we ask you to)",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Diagnostics,
                    checked = libPebbleConfig.watchConfig.verboseWatchManagerLogging,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                watchConfig = libPebbleConfig.watchConfig.copy(
                                    verboseWatchManagerLogging = it
                                )
                            )
                        )
                    },
                    isDebugSetting = true,
                ),
                basicSettingsToggleItem(
                    title = "Verbose PPoG logging",
                    description = "Detailed Pebble Protocol over GATT logging (please don't enable this unless we ask you to)",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Diagnostics,
                    checked = libPebbleConfig.bleConfig.verbosePpogLogging,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                bleConfig = libPebbleConfig.bleConfig.copy(
                                    verbosePpogLogging = it
                                )
                            )
                        )
                    },
                    isDebugSetting = true,
                ),
                basicSettingsToggleItem(
                    title = "Re-publish GATT services after BT restore",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Connectivity,
                    checked = libPebbleConfig.bleConfig.republishGattServicesOnRestore,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                bleConfig = libPebbleConfig.bleConfig.copy(
                                    republishGattServicesOnRestore = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsRestartingGattServerAfterBtPowerOn() }
                ),
                basicSettingsToggleItem(
                    title = "Reversed PPoG",
                    description = "Let the watch host the data connection when it supports it. Turn off to use the older phone-hosted mode. Reconnect for this to take effect",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Connectivity,
                    checked = libPebbleConfig.bleConfig.useReversedPpogV2,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                bleConfig = libPebbleConfig.bleConfig.copy(
                                    useReversedPpogV2 = it
                                )
                            )
                        )
                    },
                    isDebugSetting = true,
                ),
                basicSettingsToggleItem(
                    title = "Bluetooth state restoration",
                    description = "Let iOS relaunch the app to restore the watch connection. Takes effect on next app launch",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Connectivity,
                    checked = libPebbleConfig.bleConfig.centralStateRestoration,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                bleConfig = libPebbleConfig.bleConfig.copy(
                                    centralStateRestoration = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsCentralStateRestoration() },
                    isDebugSetting = true,
                ),
                basicSettingsToggleItem(
                    title = "Passive reconnection mode",
                    description = "After a failed connection, wait for the watch to become available instead of retrying repeatedly",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Connectivity,
                    checked = libPebbleConfig.bleConfig.autoConnectAfterFailure,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                bleConfig = libPebbleConfig.bleConfig.copy(
                                    autoConnectAfterFailure = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsBleAutoConnect() },
                ),
                basicSettingsToggleItem(
                    title = "Filter BLE watch scans by UUID",
                    description = "Disable this only if BLE scans are not finding your Core watch or Pebble 2",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Connectivity,
                    checked = libPebbleConfig.bleConfig.filterScanResultsByUuid,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                bleConfig = libPebbleConfig.bleConfig.copy(
                                    filterScanResultsByUuid = it
                                )
                            )
                        )
                    },
                    isDebugSetting = true,
                ),
                basicSettingsActionItem(
                    title = "Post test notification",
                    description = "Create a test notification, with actions",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Debug,
                    action = { postTestNotification(appContext) },
                    show = { pebbleFeatures.supportsPostTestNotification() },
                ),
                basicSettingsDropdownItem(
                    title = "Watch type for unknown devices",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Debug,
                    items = WatchType.entries,
                    selectedItem = libPebbleConfig.watchConfig.unknownWatchTypePlatform,
                    onItemSelected = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                watchConfig = libPebbleConfig.watchConfig.copy(
                                    unknownWatchTypePlatform = it
                                )
                            )
                        )
                    },
                    itemText = { it.name },
                    isDebugSetting = true,
                ),
                basicSettingsActionItem(
                    title = "Force JSCore GC",
                    description = "",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Debug,
                    action = {
                        libPebble.watches.value.filterIsInstance<ConnectedPebble.CompanionAppControl>()
                            .forEach {
                                it.currentCompanionAppSessions.value.filterIsInstance<PKJSApp>().firstOrNull()?.debugForceGC()
                            }
                    },
                    isDebugSetting = true,
                ),
                basicSettingsToggleItem(
                    title = "Disable FW update notifications",
                    description = "Ignore notifications for users who sideload their own firmware",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Debug,
                    checked = coreConfig.disableFirmwareUpdateNotifications,
                    onCheckChanged = {
                        coreConfigHolder.update(
                            coreConfig.copy(
                                disableFirmwareUpdateNotifications = it
                            )
                        )
                    },
                    isDebugSetting = true,
                ),
                basicSettingsActionItem(
                    title = "Do immediate background sync",
                    description = "Sync firmware updates, locker, etc manually now (happens regularly automatically)",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Debug,
                    action = {
                        GlobalScope.launch {
                            coreBackgroundSync.doBackgroundSync(this, force = true)
                        }
                    },
                    isDebugSetting = true,
                ),
                basicSettingsActionItem(
                    title = "Copy PKJS account token",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Debug,
                    action = { setShowCopyTokenDialog(true) },
                    show = { loggedIn != null },
                    isDebugSetting = true,
                ),
                basicSettingsActionItem(
                    title = "Sign Out - Pebble Account",
                    description = "Sign out of your Pebble account ($coreUser)",
                    topLevelType = TopLevelType.Phone,
                    section = Section.General,
                    action = {
                        scope.launch {
                            try {
                                Firebase.auth.signOut()
                                libPebble.requestLockerSync()
                                analyticsBackend.setUser(email = null)
                                logger.d { "User signed out" }
                            } catch (e: Exception) {
                                logger.e(e) { "Failed to sign out" }
                            }
                        }
                    },
                    show = { coreUser != null },
                ),
                basicSettingsActionItem(
                    title = "Sign In - Pebble Account",
                    description = "Sign in to backup your Pebble account to backup apps, settings, etc",
                    topLevelType = TopLevelType.Phone,
                    section = Section.General,
                    action = { showSignInDialog = true },
                    // Fork: hidden, never removed. Core-account sign-in is
                    // gone with the Firebase strip; the dialog behind this
                    // item can only offer disabled providers.
                    show = { false },
                ),
                basicSettingsActionItem(
                    title = "Sign Out - Rebble",
                    description = "Sign out of your Rebble account",
                    topLevelType = TopLevelType.Phone,
                    section = Section.General,
                    action = {
                        scope.launch {
                            pebbleAccount.setToken(null, null)
                        }
                    },
                    show = { loggedIn != null },
                ),
                basicSettingsToggleItem(
                    title = "Auto-Resume Firmware Updates",
                    description = "Automatically continue an interrupted firmware update when the watch reconnects",
                    topLevelType = TopLevelType.Phone,
                    section = Section.General,
                    checked = libPebbleConfig.watchConfig.autoResumeFirmwareUpdate,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                watchConfig = libPebbleConfig.watchConfig.copy(
                                    autoResumeFirmwareUpdate = it
                                )
                            )
                        )
                    },
                ),
                navBarNav?.let {basicSettingsActionItem(
                    title = "Show Watch Onboarding",
                    topLevelType = TopLevelType.Phone,
                    section = Section.General,
                    action = {
                        navBarNav.navigateTo(CommonRoutes.WatchOnboardingRoute)
                    },
                    show = { debugOptionsEnabled },
                ) },
                navBarNav?.let {basicSettingsActionItem(
                    title = "Show Ring Onboarding",
                    topLevelType = TopLevelType.Phone,
                    section = Section.General,
                    action = {
                        navBarNav.navigateTo(CommonRoutes.RingOnboardingRoute)
                    },
                    // Fork: hidden, never removed. RingOnboardingRoute is no
                    // longer registered in AppNavHost (ring support is
                    // unplugged), so this navigation would crash the nav host.
                    show = { false },
                ) },
                basicSettingsToggleItem(
                    title = "Emulate Timeline Webservice",
                    description = "Intercept calls to Timeline webservice, instead inserting pins locally, immediately",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Apps,
                    checked = libPebbleConfig.watchConfig.emulateRemoteTimeline,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                watchConfig = libPebbleConfig.watchConfig.copy(
                                    emulateRemoteTimeline = it
                                )
                            )
                        )
                    },
                ),
                basicSettingsToggleItem(
                    title = "Use Pebble Weather Service when apps are broken",
                    description = "If old apps are using a broken weather API, attempt to use the Pebble Weather Service instead (will only work for some apps which use OpenWeather API)",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Apps,
                    checked = coreConfig.interceptPKJSWeather,
                    onCheckChanged = {
                        coreConfigHolder.update(coreConfig.copy(interceptPKJSWeather = it))
                    },
                ),
                basicSettingsToggleItem(
                    title = "Show watch connection debug info",
                    description = "Extra debug info on devices tab",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Connectivity,
                    checked = coreConfig.showWatchConnectionDebugInfo,
                    onCheckChanged = {
                        coreConfigHolder.update(coreConfig.copy(showWatchConnectionDebugInfo = it))
                    },
                    isDebugSetting = true,
                ),
                basicSettingsToggleItem(
                    title = "Seek instead of Skip for Podcasts",
                    description = "Icons will only update on updated PebbleOS version",
                    topLevelType = TopLevelType.Phone,
                    section = Section.Music,
                    checked = libPebbleConfig.watchConfig.musicSeekWhenAvailable,
                    onCheckChanged = {
                        libPebble.updateConfig(
                            libPebbleConfig.copy(
                                watchConfig = libPebbleConfig.watchConfig.copy(
                                    musicSeekWhenAvailable = it
                                )
                            )
                        )
                    },
                    show = { pebbleFeatures.supportsMusic() },
                ),
            ) + notebookWatchAppItems + watchPrefs
        }

    return SettingsItemsState(
        rawSettingsItems = rawSettingsItems,
        debugOptionsEnabled = debugOptionsEnabled,
        anyWatchSupportsSettingsSync = anyWatchSupportsSettingsSync,
        coreConfig = coreConfig,
        healthTrackingEnabled = healthSettings.trackingEnabled,
        notebookShown = notebookShown,
    )
}

@Composable
fun WatchSettingsScreen(navBarNav: NavBarNav, topBarParams: TopBarParams) {
    Box(modifier = Modifier.background(MaterialTheme.colorScheme.background)) {
        val viewModel = koinViewModel<WatchSettingsScreenViewModel>()
        val platform = koinInject<Platform>()
        val state = rememberSettingsItemsState(navBarNav, topBarParams) ?: return

        val listState = rememberLazyListState()

        LaunchedEffect(Unit) {
            topBarParams.searchAvailable(viewModel.searchState)
            topBarParams.actions { }
            topBarParams.title("Settings")
            launch {
                topBarParams.scrollToTop.collect {
                    if (listState.firstVisibleItemIndex > 0) {
                        listState.animateScrollToItem(0)
                    } else {
                        viewModel.selectedTopLevelType = TopLevelType.Phone
                    }
                }
            }
        }
        val libPebble = rememberLibPebble()
        val libPebbleConfig by libPebble.config.collectAsState()
        val settingsSyncEnabled = libPebbleConfig.watchConfig.enableWatchSettingsSync

        val availableTopLevelTypes = remember(state.anyWatchSupportsSettingsSync, state.coreConfig, settingsSyncEnabled) {
            TopLevelType.entries.filter {
                when (it) {
                    TopLevelType.Phone -> true
                    TopLevelType.Watch -> state.anyWatchSupportsSettingsSync && settingsSyncEnabled
                    TopLevelType.All -> state.coreConfig.showAllSettingsTab
                    TopLevelType.Notifications -> false
                }
            }
        }

        val validSettingsItems =
            remember(state.rawSettingsItems, viewModel.selectedTopLevelType, state.debugOptionsEnabled) {
                state.rawSettingsItems.filter {
                    viewModel.selectedTopLevelType.show(it.topLevelType) &&
                            (state.debugOptionsEnabled || !it.isDebugSetting)
                }
            }

        val searchQuery = viewModel.searchState.query

        val filteredItems by remember(
            validSettingsItems,
            viewModel.searchState.query,
        ) {
            derivedStateOf {
                if (searchQuery.isEmpty()) {
                    validSettingsItems.filter { item -> item.show() }
                } else {
                    validSettingsItems.filter {
                        (it.title.contains(searchQuery, ignoreCase = true) ||
                                it.keywords.contains(
                                    searchQuery,
                                    ignoreCase = true
                                )) && it.show()
                    }
                }
            }
        }

        val sectionsToShowInList = remember(filteredItems) {
            topLevelSections(filteredItems.mapTo(mutableSetOf()) { it.section })
        }
        val groupedItemsToDisplay = remember(filteredItems) {
            filteredItems.groupBy { it.section }.entries.sortedBy { it.key.ordinal }
        }

        val isSearching = searchQuery.isNotEmpty()

        Scaffold {
            Column {
                // Only show tab buttons at top if there is more than one
                if (availableTopLevelTypes.size > 1) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        SingleChoiceSegmentedButtonRow {
                            availableTopLevelTypes.forEachIndexed { index, type ->
                                SegmentedButton(
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = index,
                                        count = availableTopLevelTypes.size
                                    ),
                                    selected = viewModel.selectedTopLevelType == type,
                                    onClick = { viewModel.selectedTopLevelType = type },
                                    icon = { },
                                    label = {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(
                                                type.icon(platform),
                                                contentDescription = type.name,
                                                modifier = Modifier.size(22.dp)
                                            )
                                            Text(
                                                type.displayName,
                                                fontSize = 10.sp,
                                                lineHeight = 13.sp,
                                                modifier = Modifier.padding(top = 3.dp).widthIn(min = 55.dp),
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 5.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }

                if (viewModel.selectedTopLevelType == TopLevelType.Notifications) {
                    NotificationsScreenContent(topBarParams, navBarNav)
                    return@Column
                }

                if (isSearching) {
                    // When searching, show all matching settings grouped by section (like before)
                    LazyColumn(state = listState) {
                        groupedItemsToDisplay.forEach { (section, items) ->
                            stickyHeader {
                                Box(
                                    modifier = Modifier.fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.background)
                                ) {
                                    Text(
                                        section.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(
                                            horizontal = 16.dp,
                                            vertical = 8.dp,
                                        )
                                    )
                                }
                            }
                            items(
                                items = items,
                                key = { it.title },
                            ) { item ->
                                item.Item()
                            }
                            item {
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                    }
                } else {
                    val displaced = WatchHomeNavTab.displacedTabs(
                        state.coreConfig.enableIndex,
                        state.healthTrackingEnabled,
                        state.coreConfig.preferHealthTab,
                        state.notebookShown,
                    )
                    val notificationsDisplaced = WatchHomeNavTab.Notifications in displaced
                    val healthDisplaced = WatchHomeNavTab.Health in displaced

                    // When not searching, show category list
                    LazyColumn(state = listState) {
                        if (notificationsDisplaced) {
                            item(key = "displaced_notifications") {
                                ListItem(
                                    leadingContent = {
                                        Icon(Icons.AutoMirrored.Default.ArrowForward, contentDescription = null)
                                    },
                                    headlineContent = { Text("Notifications") },
                                    shadowElevation = ELEVATION,
                                    modifier = Modifier.clickable {
                                        navBarNav.navigateTo(PebbleNavBarRoutes.NotificationsRoute)
                                    },
                                )
                            }
                        }
                        if (healthDisplaced) {
                            item(key = "displaced_health") {
                                ListItem(
                                    leadingContent = {
                                        Icon(Icons.AutoMirrored.Default.ArrowForward, contentDescription = null)
                                    },
                                    headlineContent = { Text("Health") },
                                    shadowElevation = ELEVATION,
                                    modifier = Modifier.clickable {
                                        navBarNav.navigateTo(PebbleNavBarRoutes.HealthRoute)
                                    },
                                )
                            }
                        }
                        items(
                            items = sectionsToShowInList,
                            key = { it.name },
                        ) { section ->
                            val sectionBadgeCount = filteredItems
                                .filter { it.section == section && it.badge != null && it.show() }
                                .sumOf { it.badge?.toIntOrNull() ?: 0 }
                            // Battery analytics is upstream's server-rendered page, fed by the
                            // watch-telemetry relay this fork strips; with no data source left,
                            // the entry stays visible but disabled.
                            val sectionEnabled = section != Section.Battery
                            ListItem(
                                leadingContent = {
                                    Icon(
                                        section.icon,
                                        contentDescription = null,
                                    )
                                },
                                headlineContent = { Text(section.title) },
                                trailingContent = if (sectionBadgeCount > 0) {
                                    {
                                        Badge {
                                            Text("$sectionBadgeCount")
                                        }
                                    }
                                } else null,
                                shadowElevation = ELEVATION,
                                modifier = Modifier
                                    .alpha(if (sectionEnabled) 1f else 0.38f)
                                    .clickable(enabled = sectionEnabled) {
                                    val navigateDirectlyTo = section.navigatesDirectlyTo()
                                    if (navigateDirectlyTo != null) {
                                        navBarNav.navigateTo(navigateDirectlyTo)
                                    } else {
                                        navBarNav.navigateTo(
                                            PebbleNavBarRoutes.WatchSettingsCategoryRoute(
                                                section = section.name,
                                                topLevelType = viewModel.selectedTopLevelType.name,
                                            )
                                        )
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WatchSettingsCategoryScreen(
    navBarNav: NavBarNav,
    topBarParams: TopBarParams,
    section: Section,
    topLevelType: TopLevelType,
) {
    val focusManager = LocalFocusManager.current
    val dismissInteractionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .background(MaterialTheme.colorScheme.background)
            .fillMaxSize()
            .imePadding()
            .clickable(
                interactionSource = dismissInteractionSource,
                indication = null,
            ) { focusManager.clearFocus() },
    ) {
        val state = rememberSettingsItemsState(navBarNav, topBarParams) ?: return

        LaunchedEffect(Unit) {
            topBarParams.searchAvailable(null)
            topBarParams.actions {}
            topBarParams.title(section.title)
        }

        val filteredItems = remember(state.rawSettingsItems, topLevelType, state.debugOptionsEnabled) {
            state.rawSettingsItems.filter {
                it.section == section &&
                        topLevelType.show(it.topLevelType) &&
                        (state.debugOptionsEnabled || !it.isDebugSetting) &&
                        it.show()
            }
        }

        LazyColumn {
            items(
                items = filteredItems,
                key = { it.title },
            ) { item ->
                item.Item()
            }
        }
    }
}

fun basicSettingsActionItem(
    title: String,
    topLevelType: TopLevelType,
    section: Section,
    button: @Composable (() -> Unit)? = null,
    action: (() -> Unit)? = null,
    actionIcon: ImageVector? = null,
    description: String? = null,
    keywords: String = "",
    show: () -> Boolean = { true },
    badge: String? = null,
    isDebugSetting: Boolean = false,
    onDisplayed: (@Composable () -> Unit)? = null
) = SettingsItem(
    title = title,
    topLevelType = topLevelType,
    section = section,
    keywords = keywords,
    show = show,
    badge = badge,
    isDebugSetting = isDebugSetting,
    item = {
        ListItem(
            headlineContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (badge != null) {
                        Badge {
                            Text(text = badge)
                        }
                    }
                    Spacer(modifier = Modifier.width(5.dp))
                    if (button != null) {
                        button()
                    } else {
                        Text(title)
                    }
                }
            },
            supportingContent = {
                if (description != null) {
                    Text(description, fontSize = 12.sp)
                }
            },
            trailingContent = {
                if (action != null) {
                    Icon(
                        imageVector = actionIcon ?: Icons.AutoMirrored.Default.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            },
            shadowElevation = ELEVATION,
            modifier = Modifier.run() {
                if (action != null) {
                    clickable { action() }
                } else this
            },
        )
    },
    onDisplayed = onDisplayed,
)

fun basicSettingsToggleItem(
    id: String? = null,
    title: String,
    topLevelType: TopLevelType,
    section: Section,
    checked: Boolean,
    onCheckChanged: (Boolean) -> Unit,
    description: String? = null,
    keywords: String = "",
    show: () -> Boolean = { true },
    isDebugSetting: Boolean = false,
) = SettingsItem(
    id = id,
    title = title,
    topLevelType = topLevelType,
    section = section,
    keywords = keywords,
    show = show,
    isDebugSetting = isDebugSetting,
    item = {
        ListItem(
            headlineContent = {
                Text(title)
            },
            leadingContent = {
                Checkbox(
                    checked = checked,
                    onCheckedChange = onCheckChanged,
                )
            },
            supportingContent = {
                if (description != null) {
                    Text(description, fontSize = 11.sp)
                }
            },
            shadowElevation = ELEVATION,
        )
    },
)

fun basicSettingsNumberItem(
    id: String? = null,
    title: String,
    topLevelType: TopLevelType,
    section: Section,
    value: Long,
    onValueChange: (Long) -> Unit,
    min: Int,
    max: Int,
    unit: String,
    description: String? = null,
    keywords: String = "",
    show: () -> Boolean = { true },
    isDebugSetting: Boolean = false,
    defaultValue: Long? = null,
    valueFormatter: ((Long) -> String)? = null,
    steps: Int? = null,
) = SettingsItem(
    id = id,
    title = title,
    topLevelType = topLevelType,
    section = section,
    keywords = keywords,
    show = show,
    isDebugSetting = isDebugSetting,
    item = {
        ListItem(
            headlineContent = {
                Text(title)
            },
            supportingContent = {
                var sliderPosition by remember(value) { mutableLongStateOf(value) }
                Column {
                    if (description != null) {
                        Text(description, fontSize = 11.sp)
                    }
                    val minF = remember(min) { min.toFloat() }
                    val maxF = remember(max) { max.toFloat() }
                    val resolvedSteps = steps ?: remember(max, min) {
                        val range = max - min
                        if (range in 1..100) range - 1 else 0
                    }
                    Slider(
                        value = sliderPosition.toFloat(),
                        onValueChange = { sliderPosition = it.roundToLong() },
                        valueRange = minF..maxF,
                        steps = resolvedSteps,
                        onValueChangeFinished = {
                            onValueChange(sliderPosition)
                        },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = valueFormatter?.invoke(sliderPosition) ?: "$sliderPosition $unit",
                            fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 6.dp),
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        if (defaultValue != null) {
                            TextButton(
                                onClick = {
                                    onValueChange(defaultValue)
                                },
                                enabled = value != defaultValue,
                            ) {
                                // Gravel: wraps when wider than 150 dp.
                                Text(
                                    text = "Default: ${valueFormatter?.invoke(defaultValue) ?: "$defaultValue $unit"}",
                                    modifier = Modifier.widthIn(max = 150.dp),
                                )
                            }
                        }
                    }
                }
            },
            shadowElevation = ELEVATION,
        )
    },
)

fun basicSettingsNumberFieldItem(
    id: String? = null,
    title: String,
    topLevelType: TopLevelType,
    section: Section,
    value: Long,
    onValueChange: (Long) -> Unit,
    min: Int,
    max: Int,
    unit: String,
    description: String? = null,
    keywords: String = "",
    show: () -> Boolean = { true },
    isDebugSetting: Boolean = false,
    defaultValue: Long? = null,
    valueFormatter: ((Long) -> String)? = null,
) = SettingsItem(
    id = id,
    title = title,
    topLevelType = topLevelType,
    section = section,
    keywords = keywords,
    show = show,
    isDebugSetting = isDebugSetting,
    item = {
        ListItem(
            headlineContent = {
                Text(title)
            },
            supportingContent = {
                val minL = min.toLong()
                val maxL = max.toLong()
                var textFieldValue by remember(value) {
                    val text = value.toString()
                    mutableStateOf(TextFieldValue(text, selection = TextRange(text.length)))
                }
                var isFocused by remember { mutableStateOf(false) }
                LaunchedEffect(isFocused) {
                    if (isFocused) {
                        textFieldValue = textFieldValue.copy(
                            selection = TextRange(0, textFieldValue.text.length),
                        )
                    } else if (textFieldValue.text.toLongOrNull() != value) {
                        val text = value.toString()
                        textFieldValue = TextFieldValue(
                            text = text,
                            selection = TextRange(text.length),
                        )
                    }
                }
                Column {
                    if (description != null) {
                        Text(description, fontSize = 11.sp)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 6.dp),
                    ) {
                        IconButton(
                            onClick = {
                                val newVal = (value - 1).coerceIn(minL, maxL)
                                if (newVal != value) {
                                    onValueChange(newVal)
                                }
                            },
                            enabled = value > minL,
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "Decrease")
                        }
                        OutlinedTextField(
                            value = textFieldValue,
                            onValueChange = { input ->
                                val filtered = input.text.filter { it.isDigit() }.take(6)
                                val parsed = filtered.toLongOrNull()
                                val finalText = if (parsed != null && parsed > maxL) {
                                    maxL.toString()
                                } else {
                                    filtered
                                }
                                textFieldValue = input.copy(
                                    text = finalText,
                                    selection = TextRange(finalText.length),
                                )
                                val finalParsed = finalText.toLongOrNull()
                                if (finalParsed != null && finalParsed in minL..maxL && finalParsed != value) {
                                    onValueChange(finalParsed)
                                }
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            suffix = { Text(unit) },
                            // Gravel: 110 dp plus what the font size adds to the largest value and to the unit, which
                            // the field draws in bodyLarge (material3-android 1.5.0-alpha08,
                            // internal.TextFieldImplKt.CommonDecorationBox).
                            modifier = Modifier
                                .width(
                                    110.dp + fontGrowth("$maxL", LocalTextStyle.current) +
                                        fontGrowth(unit, MaterialTheme.typography.bodyLarge)
                                )
                                .onFocusChanged { focusState ->
                                    isFocused = focusState.isFocused
                                },
                        )
                        IconButton(
                            onClick = {
                                val newVal = (value + 1).coerceIn(minL, maxL)
                                if (newVal != value) {
                                    onValueChange(newVal)
                                }
                            },
                            enabled = value < maxL,
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Increase")
                        }
                        if (valueFormatter != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = valueFormatter(value),
                                fontSize = 14.sp,
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        if (defaultValue != null) {
                            TextButton(
                                onClick = {
                                    onValueChange(defaultValue)
                                },
                                enabled = value != defaultValue,
                            ) {
                                Text(
                                    text = "Default: $defaultValue",
                                    modifier = Modifier.widthIn(max = 150.dp),
                                    maxLines = 1,
                                    lineHeight = 12.sp,
                                )
                            }
                        }
                    }
                }
            },
            shadowElevation = ELEVATION,
        )
    },
)

/**
 * Gravel: at most [max] wide or, when wider, the text's min intrinsic width (its widest stretch without a line-break
 * opportunity: ui-text-android 1.11.2, LayoutIntrinsics.getMinIntrinsicWidth) up to half the width offered, which
 * leaves the setting's title the other half.
 */
private fun Modifier.widthInOrLongestWord(max: Dp) = layout { measurable, constraints ->
    val longestWord = minOf(measurable.minIntrinsicWidth(constraints.maxHeight), constraints.maxWidth / 2)
    val width = maxOf(max.roundToPx(), longestWord).coerceIn(constraints.minWidth, constraints.maxWidth)
    val placeable = measurable.measure(constraints.copy(maxWidth = width))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

fun <T> basicSettingsDropdownItem(
    id: String? = null,
    title: String,
    description: String? = null,
    topLevelType: TopLevelType,
    section: Section,
    items: List<T>,
    selectedItem: T,
    onItemSelected: (T) -> Unit,
    itemText: @Composable (T) -> String,
    keywords: String = "",
    show: () -> Boolean = { true },
    isDebugSetting: Boolean = false,
    extraSupportingContent: (@Composable () -> Unit)? = null,
) = SettingsItem(
    id = id,
    title = title,
    topLevelType = topLevelType,
    section = section,
    keywords = keywords,
    show = show,
    isDebugSetting = isDebugSetting,
    item = {
        ListItem(
            headlineContent = {
                Text(title)
            },
            trailingContent = {
                var expanded by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { expanded = true }) {
                        // Gravel: a value wider than its slot wraps; one word wider than half the width offered
                        // breaks inside it.
                        Text(
                            text = itemText(selectedItem),
                            modifier = Modifier.widthInOrLongestWord(150.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false }
                    ) {
                        items.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(itemText(option)) },
                                onClick = {
                                    onItemSelected(option)
                                    expanded = false
                                }
                            )
                        }
                    }
                }
            },
            supportingContent = {
                Row {
                    if (description != null) {
                        Text(description, fontSize = 11.sp)
                    }
                    extraSupportingContent?.invoke()
                }
            },
            shadowElevation = ELEVATION,
        )
    }
)

private const val SHOW_DEBUG_OPTIONS_SETTINGS_KEY = "showDebugOptions"

fun Settings.showDebugOptions() = getBoolean(SHOW_DEBUG_OPTIONS_SETTINGS_KEY, false)

@Composable
fun PKJSCopyTokenDialog(onDismissRequest: () -> Unit) {
    val libPebble = rememberLibPebble()
    val lockerEntriesFlow = remember { libPebble.getAllLockerBasicInfo() }
    val lockerEntries by lockerEntriesFlow.collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    Dialog(
        onDismissRequest = onDismissRequest,
    ) {
        Card(
            modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            ) {
                Text(
                    "Copy Account Token",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                LazyColumn(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    items(lockerEntries.size) {
                        val lockerEntry = lockerEntries[it]
                        Column {
                            ListItem(
                                headlineContent = {
                                    Text(lockerEntry.title)
                                },
                                supportingContent = {
                                    Text(lockerEntry.developerName)
                                },
                                modifier = Modifier.clickable {
                                    scope.launch {
                                        val token =
                                            libPebble.getAccountToken(lockerEntry.id)
                                        if (token != null) {
                                            launch {
                                                clipboard.setClipEntry(makeTokenClipEntry(token))
                                            }
                                        } else {
                                            logger.e { "Failed to get account token for ${lockerEntry.id}" }
                                        }
                                        onDismissRequest()
                                    }
                                },
                                shadowElevation = ELEVATION,
                            )
                        }
                    }
                }
            }
        }
    }
}

expect fun getPlatformSTTLanguages(): List<Pair<String, String>>

@Composable
fun STTLanguageDialog(
    onLanguageSelected: (String?) -> Unit,
    onDismissRequest: () -> Unit,
    selectedLanguage: String?,
) {
    var targetLanguage by remember { mutableStateOf(selectedLanguage) }
    M3Dialog(
        onDismissRequest = onDismissRequest,
        icon = { Icon(Icons.Default.Language, contentDescription = null) },
        title = { Text("Select language") },
        buttons = {
            TextButton(
                onClick = onDismissRequest
            ) {
                Text("Cancel")
            }
            TextButton(
                onClick = {
                    onLanguageSelected(targetLanguage)
                }
            ) {
                Text("OK")
            }
        }
    ) {
        val supportedLanguages = remember { getPlatformSTTLanguages() }
        LazyColumn {
            items(supportedLanguages.size) {
                val (code, name) = supportedLanguages[it]
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            targetLanguage = if (targetLanguage == code) {
                                null
                            } else {
                                code
                            }
                        }
                        .padding(16.dp)
                ) {
                    Checkbox(
                        checked = targetLanguage == code,
                        onCheckedChange = {
                            targetLanguage = if (it) {
                                code
                            } else {
                                null
                            }
                        }
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(name)
                }
            }
        }
    }
}

@Composable
fun SpokenLanguagePickerDialog(
    selectedCode: String?,
    onLanguageSelected: (String?) -> Unit,
    onDismissRequest: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val options = remember { SpokenLanguageOptions }
    val filtered = remember(query, options) {
        if (query.isBlank()) {
            options
        } else {
            val q = query.trim().lowercase()
            options.filter { (code, name) ->
                name.lowercase().contains(q) || code.lowercase().contains(q)
            }
        }
    }
    val showAutomatic = query.isBlank() || "automatic".contains(query.trim().lowercase())
    M3Dialog(
        onDismissRequest = onDismissRequest,
        icon = { Icon(Icons.Default.Language, contentDescription = null) },
        title = { Text("Spoken Language") },
        buttons = {
            TextButton(onClick = onDismissRequest) { Text("Cancel") }
        },
    ) {
        Column(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Search languages") },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                if (showAutomatic) {
                    item(key = "__automatic__") {
                        SpokenLanguageRow(
                            label = "Automatic",
                            selected = selectedCode == null,
                            onClick = { onLanguageSelected(null) },
                        )
                    }
                }
                items(filtered, key = { it.first }) { (code, name) ->
                    SpokenLanguageRow(
                        label = name,
                        selected = selectedCode == code,
                        onClick = { onLanguageSelected(code) },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Note: Selecting a language may improve accuracy for that language but not all languages on this list are guaranteed to be supported.",
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun SpokenLanguageRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

expect fun makeTokenClipEntry(token: String): ClipEntry

expect fun openGoogleFitApp(uiContext: PlatformUiContext?)

object SettingsKeys {
    const val KEY_ENABLE_MEMFAULT_UPLOADS = "enable_memfault_uploads"
    const val KEY_ENABLE_FIREBASE_UPLOADS = "enable_firebase_uploads"
    const val KEY_ENABLE_MIXPANEL_UPLOADS = "enable_mixpanel_uploads"
}

enum class RegularSyncInterval(
    val period: Duration,
    val displayName: String,
) {
    SixHours(6.hours, "6 hours"),
    TwelveHours(12.hours, "12 hours"),
    TwentyFourHours(24.hours, "24 hours"),
    ;

    companion object {
        fun from(period: Duration): RegularSyncInterval = entries.find { it.period == period } ?: SixHours
    }
}

enum class WeatherSyncInterval(
    val period: Duration,
    val displayName: String,
) {
    FifteenMinutes(15.minutes, "15 minutes"),
    ThirtyMinutes(30.minutes, "30 minutes"),
    OneHour(1.hours, "1 hour"),
    SixHours(6.hours, "6 hours"),
    ;

    companion object {
        fun from(period: Duration): WeatherSyncInterval = entries.find { it.period == period } ?: OneHour
    }
}
