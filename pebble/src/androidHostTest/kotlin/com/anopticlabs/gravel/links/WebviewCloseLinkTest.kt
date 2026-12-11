package com.anopticlabs.gravel.links

import com.anopticlabs.gravel.install.IncomingFileReader
import com.anopticlabs.gravel.install.IncomingFileStore
import com.anopticlabs.gravel.install.IncomingFiles
import com.anopticlabs.gravel.install.SideloadInstaller
import com.anopticlabs.gravel.install.SideloadTarget
import com.eygraber.uri.Uri
import coredevices.analytics.CoreAnalytics
import coredevices.database.AppstoreSourceDao
import coredevices.pebble.RealPebbleDeepLinkHandler
import coredevices.pebble.account.PebbleAccount
import io.rebble.libpebblecommon.connection.LibPebble
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.io.files.Path
import kotlinx.io.files.SystemTemporaryDirectory
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.uuid.Uuid

/** The link handler does not act on a settings-page close link (pebblejs://close): it returns false without touching LibPebble. */
class WebviewCloseLinkTest {
    private val scope = CoroutineScope(Dispatchers.Default)

    @AfterTest
    fun cleanUp() = scope.cancel()

    private inline fun <reified T : Any> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("${method.name} is not used here")
        } as T

    @Test
    fun aCloseLinkTouchesNothing() {
        val handler = RealPebbleDeepLinkHandler(
            unused<PebbleAccount>(), unused<LibPebble>(), unused<CoreAnalytics>(), unused<AppstoreSourceDao>(),
            IncomingFiles(unused<IncomingFileReader>(), IncomingFileStore(Path(SystemTemporaryDirectory, "unused-${Uuid.random()}"))),
            SideloadInstaller(unused<SideloadTarget>(), scope),
        )
        for (link in listOf("pebblejs://close#%7B%22a%22%3A1%7D", "pebblejs://closed#data")) {
            assertFalse(handler.handle(Uri.parse(link)), link)
        }
    }
}
