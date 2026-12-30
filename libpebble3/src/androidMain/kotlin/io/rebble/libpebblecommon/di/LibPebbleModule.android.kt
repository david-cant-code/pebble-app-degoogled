package io.rebble.libpebblecommon.di

import android.app.Application
import com.anopticlabs.gravel.pkjs.InstalledWatchappData
import com.anopticlabs.gravel.pkjs.SavedWatchappData
import com.anopticlabs.gravel.pkjs.WatchappIds
import com.anopticlabs.gravel.pkjs.WatchesToClearFile
import com.anopticlabs.gravel.pkjs.WatchesToClearStore
import com.anopticlabs.gravel.pkjs.installWatchappIds
import io.rebble.libpebblecommon.calendar.AndroidCalendarActionHandler
import io.rebble.libpebblecommon.calendar.AndroidSystemCalendar
import io.rebble.libpebblecommon.calendar.PlatformCalendarActionHandler
import io.rebble.libpebblecommon.calendar.SystemCalendar
import io.rebble.libpebblecommon.calls.LegacyPhoneReceiver
import io.rebble.libpebblecommon.calls.NotificationCallDetector
import io.rebble.libpebblecommon.calls.SystemCallLog
import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.OtherPebbleApps
import io.rebble.libpebblecommon.connection.PhoneCapabilities
import io.rebble.libpebblecommon.connection.PlatformFlags
import io.rebble.libpebblecommon.connection.bt.ble.BlePlatformConfig
import io.rebble.libpebblecommon.connection.bt.classic.pebble.BtClassicConnector
import io.rebble.libpebblecommon.connection.endpointmanager.timeline.AndroidNotificationActionHandler
import io.rebble.libpebblecommon.connection.endpointmanager.timeline.PlatformNotificationActionHandler
import io.rebble.libpebblecommon.contacts.SystemContacts
import io.rebble.libpebblecommon.io.rebble.libpebblecommon.calls.AndroidPhoneReceiver
import io.rebble.libpebblecommon.io.rebble.libpebblecommon.calls.AndroidSystemCallLog
import io.rebble.libpebblecommon.connection.bt.classic.transport.AndroidClassicScanner
import io.rebble.libpebblecommon.connection.bt.classic.transport.ClassicScanner
import io.rebble.libpebblecommon.io.rebble.libpebblecommon.connection.bt.classic.transport.AndroidBtClassicConnector
import io.rebble.libpebblecommon.io.rebble.libpebblecommon.contacts.AndroidSystemContacts
import io.rebble.libpebblecommon.io.rebble.libpebblecommon.music.AndroidSystemMusicControl
import io.rebble.libpebblecommon.io.rebble.libpebblecommon.notification.AndroidNotificationAppsSync
import io.rebble.libpebblecommon.io.rebble.libpebblecommon.notification.AndroidPackageChangedReceiver
import io.rebble.libpebblecommon.io.rebble.libpebblecommon.notification.AndroidPebbleNotificationListenerConnection
import io.rebble.libpebblecommon.io.rebble.libpebblecommon.notification.NotificationHandler
import io.rebble.libpebblecommon.io.rebble.libpebblecommon.util.AndroidSystemGeolocation
import io.rebble.libpebblecommon.music.SystemMusicControl
import io.rebble.libpebblecommon.imaging.NotificationImageProvider
import io.rebble.libpebblecommon.notification.NotificationAppsSync
import io.rebble.libpebblecommon.notification.NotificationImageStore
import io.rebble.libpebblecommon.notification.NotificationListenerConnection
import io.rebble.libpebblecommon.notification.processor.BasicNotificationProcessor
import io.rebble.libpebblecommon.packets.PhoneAppVersion
import io.rebble.libpebblecommon.packets.ProtocolCapsFlag
import io.rebble.libpebblecommon.pebblekit.PebbleKitComponentState
import io.rebble.libpebblecommon.pebblekit.classic.PebbleKitClassicStartListeners
import io.rebble.libpebblecommon.pebblekit.classic.PebbleKitProviderNotifier
import io.rebble.libpebblecommon.pebblekit.two.PebbleKitCompanionRegistry
import io.rebble.libpebblecommon.pebblekit.two.PebbleKitWatchIdentity
import io.rebble.libpebblecommon.pebblekit.two.createPebbleKit2ProviderState
import io.rebble.libpebblecommon.util.OtherPebbleAndroidApps
import io.rebble.libpebblecommon.util.SystemGeolocation
import org.koin.core.module.Module
import org.koin.core.module.dsl.scopedOf
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.bind
import org.koin.dsl.module

actual val platformModule: Module = module {
    single {
        PhoneCapabilities(
            CommonPhoneCapabilities + setOf(
                ProtocolCapsFlag.SupportsExtendedMusicProtocol,
                ProtocolCapsFlag.SupportsImageFetch,
                ProtocolCapsFlag.SupportsTwoWayDismissal,
            )
        )
    }
    single {
        PlatformFlags(
            PhoneAppVersion.PlatformFlag.makeFlags(PhoneAppVersion.OSType.Android, emptyList())
        )
    }
    singleOf(::AndroidPebbleNotificationListenerConnection) bind NotificationListenerConnection::class
    singleOf(::AndroidNotificationActionHandler) bind PlatformNotificationActionHandler::class
    singleOf(::AndroidNotificationAppsSync) bind NotificationAppsSync::class
    singleOf(::AndroidSystemCalendar) bind SystemCalendar::class
    singleOf(::AndroidCalendarActionHandler) bind PlatformCalendarActionHandler::class
    singleOf(::AndroidSystemCallLog) bind SystemCallLog::class
    singleOf(::AndroidSystemMusicControl) bind SystemMusicControl::class
    singleOf(::AndroidSystemGeolocation) bind SystemGeolocation::class
    singleOf(::AndroidPackageChangedReceiver)
    singleOf(::OtherPebbleAndroidApps) bind OtherPebbleApps::class
    singleOf(::AndroidSystemContacts) bind SystemContacts::class
    singleOf(::AndroidPhoneReceiver) bind LegacyPhoneReceiver::class
    singleOf(::NotificationCallDetector)
    single { get<AppContext>().context }
    single { get<AppContext>().context as Application }
    single { NotificationHandler(setOf(get<BasicNotificationProcessor>()), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    singleOf(::BasicNotificationProcessor)
    singleOf(::NotificationImageStore) bind NotificationImageProvider::class
    single { get<Application>().contentResolver }
    single { PlatformConfig(syncNotificationApps = false) }
    single { BlePlatformConfig(
        delayBleConnectionsAfterAppStart = true,
        delayBleDisconnections = true,
        supportsBtClassic = true,
        supportsGattAutoConnect = true,
    ) }

    scope<ConnectionScope> {
        scopedOf(::AndroidBtClassicConnector) bind BtClassicConnector::class
    }

    singleOf(::AndroidClassicScanner) bind ClassicScanner::class

    single { PebbleKitComponentState.create(get(), get(), get()) }
    single { PebbleKitClassicStartListeners.create(get(), get(), get(), get(), get()) }
    single { PebbleKitProviderNotifier.create(get<LibPebble>(), get(), get(), get(), get()) }
    single { PebbleKitCompanionRegistry.create(get<LibPebble>(), get(), get()) }
    single { PebbleKitWatchIdentity() }
    single<WatchappIds> { installWatchappIds(get<AppContext>().context) }
    single<SavedWatchappData> { InstalledWatchappData(get<AppContext>().context) }
    single<WatchesToClearStore> { WatchesToClearFile(get<AppContext>().context) }
    single { createPebbleKit2ProviderState(get(), get<LibPebble>(), get(), get(), get()) }
}
