package com.anopticlabs.gravel.rebble

import com.eygraber.uri.Uri
import coredevices.pebble.PebbleDeepLinkHandler
import coredevices.pebble.account.BootConfigProvider
import coredevices.pebble.account.PebbleAccount
import coredevices.pebble.account.RealBootConfigProvider
import coredevices.pebble.account.RealPebbleAccount
import coredevices.pebble.services.PebbleAccountProvider
import io.rebble.libpebblecommon.connection.TokenProvider
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.koin.mp.KoinPlatform
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Rebble sign-in is unplugged in the running app's graph, which the host-side sentinel can only read as source. */
class RebbleSignInGraphTest {
    @Test
    fun theGraphIsSignedOutWithNoBootConfig() {
        val koin = KoinPlatform.getKoin()
        assertSame(SignedOutPebbleAccount, koin.get<PebbleAccount>())
        assertSame(SignedOutPebbleAccount, koin.get<PebbleAccountProvider>().get())
        assertSame(NoBootConfig, koin.get<BootConfigProvider>())
        assertNull(koin.getOrNull<RealPebbleAccount>())
        assertNull(koin.getOrNull<RealBootConfigProvider>())
    }

    @Test
    fun theDeepLinkHandlerRefusesTheSignInLink() {
        val link = Uri.parse("pebble://custom-boot-config-url/https%3A%2F%2Fboot.example%2Fapi%2Fstage2%2F%3Faccess_token%3Dabc%26t%3D1")
        assertFalse(KoinPlatform.getKoin().get<PebbleDeepLinkHandler>().handle(link))
    }

    @Test
    fun watchappsGetNoAccountBasis() = runBlocking {
        assertNull(KoinPlatform.getKoin().get<TokenProvider>().getDevToken())
    }
}
