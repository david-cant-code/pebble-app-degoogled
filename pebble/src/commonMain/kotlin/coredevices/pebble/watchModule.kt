package coredevices.pebble

import co.touchlab.kermit.Logger
import com.anopticlabs.gravel.install.IncomingFileStore
import com.anopticlabs.gravel.install.IncomingFiles
import com.anopticlabs.gravel.install.LibPebbleSideloadTarget
import com.anopticlabs.gravel.install.SideloadInstaller
import com.anopticlabs.gravel.firmware.PebbleOsChangelogListSource
import com.anopticlabs.gravel.pkjs.UnreportedNetworkDenyEnforcement
import com.anopticlabs.gravel.places.BuiltInPlaces
import com.anopticlabs.gravel.rebble.RebbleStoreAcknowledgement
import com.anopticlabs.gravel.rebble.RebbleStoreSwitch
import com.anopticlabs.gravel.rebble.NoBootConfig
import com.anopticlabs.gravel.rebble.SignedOutPebbleAccount
import com.anopticlabs.gravel.ui.AppSetupSpeech
import com.anopticlabs.gravel.ui.NotebookSetupViewModel
import com.anopticlabs.gravel.ui.SetupSpeech
import com.anopticlabs.gravel.ui.TextModelsViewModel
import coredevices.pebble.health.createPlatformHealthManager
import coredevices.pebble.health.createRestingHeartRateWriter
import coredevices.pebble.account.BootConfigProvider
import coredevices.pebble.account.FirestoreKnownWatchesDao
import coredevices.pebble.account.FirestoreKnownWatchesSync
import coredevices.pebble.account.FirestoreLocker
import coredevices.pebble.account.FirestoreLockerDao
import coredevices.pebble.account.LibPebbleLockerProxy
import coredevices.pebble.account.PebbleAccount
import coredevices.pebble.account.PebbleTokenProvider
import coredevices.pebble.account.RealFirestoreKnownWatchesSync
import coredevices.pebble.account.RealFirestoreLocker
import coredevices.pebble.firmware.BatteryChargedNotifier
import coredevices.pebble.firmware.Cohorts
import coredevices.pebble.firmware.FirmwareArtifactExpectations
import coredevices.pebble.firmware.FirmwareUpdateCheck
import coredevices.pebble.firmware.FirmwareUpdateUiTracker
import coredevices.pebble.firmware.GithubReleases
import coredevices.pebble.firmware.RealBatteryChargedNotifier
import coredevices.pebble.firmware.RealFirmwareUpdateUiTracker
import coredevices.pebble.firmware.VerifiedFirmwareInstaller
import coredevices.pebble.firmware.postWatchFullyChargedNotification
import coredevices.pebble.services.AppstoreCache
import coredevices.pebble.services.AppstoreService
import coredevices.pebble.services.AppstoreSourceInitializer
import coredevices.pebble.services.EngDashOta
import coredevices.pebble.services.HybridTranscription
import coredevices.pebble.services.LanguagePackRepository
import coredevices.pebble.services.AnalyticsHeartbeatQueue
import coredevices.pebble.services.AnalyticsIngest
import coredevices.pebble.services.ContactDeveloperApi
import coredevices.pebble.services.NullTranscriptionProvider
import coredevices.pebble.services.PebbleAccountProvider
import coredevices.pebble.services.PebbleBootConfigService
import coredevices.pebble.services.PebbleHttpClient
import coredevices.pebble.services.PebbleWebServices
import coredevices.pebble.services.RealAppstoreCache
import coredevices.pebble.services.RealPebbleWebServices
import coredevices.pebble.services.STTRouter
import coredevices.pebble.ui.AppStoreCollectionScreenViewModel
import coredevices.pebble.ui.AppstoreSettingsScreenViewModel
import coredevices.pebble.ui.ContactsViewModel
import coredevices.pebble.ui.LockerAppViewModel
import coredevices.pebble.ui.LockerViewModel
import coredevices.pebble.ui.ModelManagementScreenViewModel
import coredevices.pebble.ui.NativeLockerAddUtil
import coredevices.pebble.ui.NotificationAppScreenViewModel
import coredevices.pebble.ui.NotificationAppsScreenViewModel
import coredevices.pebble.ui.NotificationScreenViewModel
import coredevices.pebble.ui.SharedLockerViewModel
import coredevices.pebble.ui.HealthViewModel
import coredevices.pebble.ui.WatchHomeViewModel
import coredevices.pebble.ui.WatchOnboardingFinished
import coredevices.pebble.ui.WatchSettingsScreenViewModel
import coredevices.pebble.weather.OpenWeather25Interceptor
import coredevices.pebble.weather.WeatherFetcher
import coredevices.pebble.weather.YahooWeatherInterceptor
import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.auth.auth
import dev.jordond.compass.Place
import dev.jordond.compass.autocomplete.Autocomplete
import io.ktor.client.HttpClient
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.rebble.libpebblecommon.BleConfig
import io.rebble.libpebblecommon.LibPebbleConfig
import io.rebble.libpebblecommon.NotificationConfig
import io.rebble.libpebblecommon.WatchConfig
import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.connection.ConnectedPebble
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.HealthDataApi
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.LibPebble3
import io.rebble.libpebblecommon.connection.NotificationApps
import io.rebble.libpebblecommon.connection.TokenProvider
import io.rebble.libpebblecommon.connection.WebServices
import io.rebble.libpebblecommon.js.InjectedPKJSHttpInterceptors
import io.rebble.libpebblecommon.locker.getLockerPBWCacheDirectory
import io.rebble.libpebblecommon.util.SystemGeolocation
import io.rebble.libpebblecommon.util.getTempFilePath
import io.rebble.libpebblecommon.voice.TranscriptionProvider
import io.rebble.libpebblecommon.web.LockerEntry
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.Json
import org.koin.core.module.Module
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.bind
import org.koin.dsl.binds
import org.koin.dsl.module
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.uuid.Uuid

val watchModule = module {
    single {
        Logger.d("watchModule get LibPebble3")
        LibPebble3.create(
            get(),
            get(),
            get(),
            get(),
            flow { emitAll(Firebase.auth.idTokenChanged) }
                .map { try { it?.getIdToken(false) } catch (e: Exception) { Logger.w(e) { "Failed to get ID token" }; null } }
                .stateIn(GlobalScope, started = SharingStarted.Lazily, initialValue = null),
            get(),
            get(),
            // Gravel: bound by the platform's app module; absent fails closed.
            networkDenyEnforcement = getOrNull() ?: UnreportedNetworkDenyEnforcement,
            // Gravel: the Notebook watch app, where the platform's app module binds it.
            watchAppCaptures = getOrNull(),
            // Gravel: bound in utilModule.
            pbwDownloadGate = get(),
        )
    } binds arrayOf(LibPebble3::class, NotificationApps::class, SystemGeolocation::class)

    includes(platformWatchModule)

    single { object : PebbleAccountProvider {
        override fun get(): PebbleAccount {
            return this@single.get()
        }
    } } bind PebbleAccountProvider::class
    singleOf(::PebbleAppDelegate)
    singleOf(::RealFirmwareUpdateUiTracker) bind FirmwareUpdateUiTracker::class
    single<BatteryChargedNotifier> {
        val appContext: AppContext = get()
        RealBatteryChargedNotifier(get()) { postWatchFullyChargedNotification(appContext, it) }
    }
    factory<Clock> { Clock.System }
    // Gravel: no Rebble sign-in (DESIGN_NOTES "Rebble services").
    single<PebbleAccount> { SignedOutPebbleAccount }
    single { FirestoreLockerDao { get() } }
    single { FirestoreKnownWatchesDao { get() } }
    // Fork: pins useGoogleFit=false on Android; see PlatformHealthManager.
    single { createPlatformHealthManager() }
    // Fork: resting HR goes to Health Connect directly (health-kmp has no such type).
    single { createRestingHeartRateWriter(get()) }
    singleOf(::RealFirestoreLocker) bind FirestoreLocker::class
    singleOf(::RealFirestoreKnownWatchesSync) bind FirestoreKnownWatchesSync::class
    singleOf(::RealAppstoreCache) bind AppstoreCache::class
    // Gravel: place lookups come from the built-in town list, never the platform geocoder.
    single { BuiltInPlaces() }
    single { get<BuiltInPlaces>().geocoder() }
    single<Autocomplete<Place>> { get<BuiltInPlaces>().autocomplete() }
    single<HealthDataApi> { get<LibPebble>() }
    single { InjectedPKJSHttpInterceptors(
        listOf(
            get<OpenWeather25Interceptor>(),
            get<YahooWeatherInterceptor>(),
        )
    ) }
    factory { p ->
        AppstoreService(get(), get(), p.get(), get(), get(), get(), get(), get(), get(), get())
    }
    single {
        object : LibPebbleLockerProxy {
            fun activeWatch() = get<LibPebble>().watches.value.filterIsInstance<ConnectedPebbleDevice>().firstOrNull()

            override fun getAllLockerUuids(): Flow<List<Uuid>> {
                return get<LibPebble>().getAllLockerUuids()
            }

            override suspend fun addAppsToLocker(apps: List<LockerEntry>) {
                get<LibPebble>().addAppsToLocker(apps)
            }

            override suspend fun waitUntilAppSyncedToWatch(
                id: Uuid,
                timeout: Duration
            ): Boolean {
                val watch = activeWatch()
                if (watch == null) {
                    return false
                }
                return get<LibPebble>().waitUntilAppSyncedToWatch(id, watch.identifier, timeout)
            }

            override suspend fun startAppOnWatch(id: Uuid): Boolean {
                get<LibPebble>().launchApp(id)
                return true
            }
        }
    } bind LibPebbleLockerProxy::class
    single<BootConfigProvider> { NoBootConfig }
    factoryOf(::RealPebbleWebServices) binds arrayOf(WebServices::class, PebbleWebServices::class)
    // Gravel: built by hand, so the handler's clock keeps its default.
    single { RealPebbleDeepLinkHandler(get(), get(), get(), get(), get(), get()) } bind PebbleDeepLinkHandler::class
    single { IncomingFileStore(getTempFilePath(get(), "incoming-files")) }
    singleOf(::IncomingFiles)
    single { SideloadInstaller(LibPebbleSideloadTarget(get()), GlobalScope) }
    factory {
        PebbleHttpClient(pebbleAccount = get(), httpClient = get(), libPebble = lazy { get() })
    } bind PebbleBootConfigService::class
    factoryOf(::LibPebbleConfig)
    singleOf(::EngDashOta)
    singleOf(::AnalyticsIngest)
    singleOf(::AnalyticsHeartbeatQueue)
    singleOf(::ContactDeveloperApi)
    factoryOf(::Cohorts)
    // Gravel: Core-watch updates come from the public PebbleOS GitHub releases
    // (cohorts rejects Core hardware).
    singleOf(::FirmwareArtifactExpectations)
    singleOf(::PebbleOsChangelogListSource)
    singleOf(::GithubReleases)
    single {
        // Fork: download+verify+sideload pipeline for firmware installs. Reuses
        // upstream's firmware cache directory (unique per-install filenames);
        // LibPebble resolves lazily because it is itself created in this module.
        val appContext = get<AppContext>()
        val libPebble = lazy { get<LibPebble>() }
        VerifiedFirmwareInstaller(
            httpClient = get(),
            expectations = get(),
            downloadDirectory = { getLockerPBWCacheDirectory(appContext) },
            watchUpdateStates = { identifierKey ->
                libPebble.value.watches.map { watches ->
                    val device = watches.firstOrNull { it.identifier.asString == identifierKey }
                    (device as? ConnectedPebble.Firmware)?.firmwareUpdateState
                }
            },
        )
    }
    singleOf(::FirmwareUpdateCheck)
    factoryOf(::PebbleFeatures)
    factoryOf(::WeatherFetcher)
    factoryOf(::LanguagePackRepository)
    factoryOf(::NativeLockerAddUtil)
    singleOf(::WatchOnboardingFinished)
    factoryOf(::AppstoreSourceInitializer)
    factoryOf(::OpenWeather25Interceptor)
    factoryOf(::YahooWeatherInterceptor)
    factoryOf(::PebbleTokenProvider) bind TokenProvider::class
    factoryOf(::NullTranscriptionProvider) bind TranscriptionProvider::class
    factory {
        WatchConfig(multipleConnectedWatchesSupported = false)
    }
    factory { NotificationConfig() }
    factory { BleConfig() }
    single {
        Json {
            // Important that everything uses this - otherwise future additions to web apis will
            // crash the app.
            ignoreUnknownKeys = true
        }
    }

    single {
        HttpClient {
            install(ContentNegotiation) {
                json(json = get())
            }
        }
    }
    single {
        HybridTranscription(
            get(),
            lazy { get<LibPebble3>() },
            get(),
        )
    }
    single {
        STTRouter(
            hybrid = get(),
            // Gravel: Rebble dictation is unplugged (DESIGN_NOTES, Rebble services).
            rebble = NullTranscriptionProvider(),
            whisperService = get(),
            coreConfigFlow = get(),
        )
    } bind TranscriptionProvider::class

    viewModelOf(::WatchHomeViewModel)
    viewModelOf(::NotificationScreenViewModel)
    viewModelOf(::NotificationAppScreenViewModel)
    viewModelOf(::NotificationAppsScreenViewModel)
    viewModelOf(::LockerViewModel)
    singleOf(::SharedLockerViewModel)
    viewModelOf(::LockerAppViewModel)
    viewModelOf(::AppstoreSettingsScreenViewModel)
    viewModelOf(::ContactsViewModel)
    viewModelOf(::WatchSettingsScreenViewModel)
    viewModel { p ->
        AppStoreCollectionScreenViewModel(
            get(),
            get(),
            get(),
            p.get(),
            p.get(),
            p.getOrNull()
        )
    }
    viewModelOf(::ModelManagementScreenViewModel)
    // Gravel: reached only where the Notebook binds TextModels.
    viewModelOf(::TextModelsViewModel)
    factory<SetupSpeech> { AppSetupSpeech(get(), get()) }
    viewModelOf(::NotebookSetupViewModel)
    viewModelOf(::HealthViewModel)
    singleOf(::RebbleStoreAcknowledgement)
    singleOf(::RebbleStoreSwitch)
    // Gravel: upstream binds a SearchClient for Rebble's store index here.
}

expect val platformWatchModule: Module

enum class Platform {
    IOS,
    Android,
}