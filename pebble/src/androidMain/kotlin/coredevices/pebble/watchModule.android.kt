package coredevices.pebble

import android.content.Context
import com.anopticlabs.gravel.install.AndroidIncomingFileReader
import com.anopticlabs.gravel.install.IncomingFileReader
import com.anopticlabs.gravel.weather.AndroidLocationAccess
import com.anopticlabs.gravel.weather.LocationAccess
import io.rebble.libpebblecommon.connection.AppContext
import org.koin.core.module.Module
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module

actual val platformWatchModule: Module = module {
    single {
        val context = get<Context>()
        AppContext(context.applicationContext)
    }
    single<Platform> { Platform.Android }
    singleOf(::PebbleAndroidDelegate)
    single<LocationAccess> { AndroidLocationAccess(get(), get()) }
    single<IncomingFileReader> { AndroidIncomingFileReader(get()) }
}