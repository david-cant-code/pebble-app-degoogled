package com.anopticlabs.gravel.rebble

import com.russhwolf.settings.MapSettings
import coredevices.pebble.account.BootConfig
import coredevices.pebble.account.PebbleTokenProvider
import coredevices.pebble.account.RealBootConfigProvider
import coredevices.pebble.account.RealPebbleAccount
import coredevices.pebble.account.RealPebbleAccountTest
import coredevices.pebble.account.UsersMeResponse
import coredevices.pebble.account.UsersMeUser
import coredevices.pebble.services.PebbleBootConfigService
import coredevices.util.security.DecryptResult
import coredevices.util.security.SecretCipher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RebbleSignInTest {

    @Test
    fun theSignedOutAccountDropsASignIn() = runTest {
        SignedOutPebbleAccount.setToken("token", "https://boot.example/stage2")
        SignedOutPebbleAccount.setDevPortalId()
        assertNull(SignedOutPebbleAccount.loggedIn.value)
        assertNull(SignedOutPebbleAccount.devToken.value)
    }

    @Test
    fun thereIsNoBootConfig() = runTest {
        NoBootConfig.setUrl("https://boot.example/stage2")
        assertNull(NoBootConfig.getUrl())
        assertNull(NoBootConfig.getBootConfig())
    }

    @Test
    fun watchappsGetNoAccountBasisFromTheSignedOutAccount() = runTest {
        assertNull(PebbleTokenProvider(RealPebbleAccountTest.FakeUsersDao, SignedOutPebbleAccount).getDevToken())
    }

    @Test
    fun removesEverythingASignInStored() = runTest {
        val settings = MapSettings().apply { putString(UNRELATED, "kept") }
        val bootConfig = RealBootConfigProvider(settings, BootConfigService)
        val account = RealPebbleAccount(settings, UsersMe, bootConfig, RealPebbleAccountTest.FakeUsersDao, ReversingCipher)
        account.setToken("token", "https://boot.example/stage2")
        assertEquals(6, settings.keys.size, "the sign-in stored token, dev id, boot URL, boot config and fetch time")

        assertEquals(true, removeRebbleSignIn(settings) { true })
        assertEquals(setOf(UNRELATED), settings.keys)
    }

    @Test
    fun emptiesTheLogCopiesBeforeRemovingEachItem() = runTest {
        for (key in SIGN_IN_KEYS) {
            val settings = MapSettings().apply {
                putString(key, "stored")
                putString(UNRELATED, "kept")
            }
            var keyWhileEmptying: Boolean? = null
            assertEquals(true, removeRebbleSignIn(settings) { keyWhileEmptying = settings.hasKey(key); true }, key)
            assertEquals(true, keyWhileEmptying, key)
            assertEquals(setOf(UNRELATED), settings.keys, key)
        }
    }

    @Test
    fun withNothingStoredNothingRuns() = runTest {
        val settings = MapSettings().apply { putString(UNRELATED, "kept") }
        var emptied = false
        assertNull(removeRebbleSignIn(settings, beforeDeleting = { error("called") }) { emptied = true; true })
        assertFalse(emptied)
        assertEquals(setOf(UNRELATED), settings.keys)
    }

    @Test
    fun beforeDeletingRunsOnceBeforeTheLogCopiesAndTheData() = runTest {
        for (key in SIGN_IN_KEYS) {
            val settings = MapSettings().apply { putString(key, "stored") }
            val steps = mutableListOf<String>()
            removeRebbleSignIn(settings, beforeDeleting = { steps += "before, stored ${settings.hasKey(key)}" }) {
                steps += "empty"
                true
            }
            assertEquals(listOf("before, stored true", "empty"), steps, key)
        }
    }

    @Test
    fun removesTheDataWhenACopyRemains() = runTest {
        val settings = MapSettings().apply { putString(SIGN_IN_KEYS.first(), "stored") }
        assertEquals(false, removeRebbleSignIn(settings) { false })
        assertTrue(settings.keys.isEmpty())
    }

    @Test
    fun removesTheDataWhenEmptyingThrows() = runTest {
        val settings = MapSettings().apply { putString(SIGN_IN_KEYS.first(), "stored") }
        assertFailsWith<IllegalStateException> { removeRebbleSignIn(settings) { error("disk") } }
        assertTrue(settings.keys.isEmpty())
    }

    private object UsersMe : RealPebbleAccountTest.FakeWebServices() {
        override suspend fun fetchUsersMePebble() = UsersMeResponse(listOf(UsersMeUser(id = "dev-id", votedIds = emptyList())))
    }

    private object BootConfigService : PebbleBootConfigService {
        override suspend fun getBootConfig(url: String) = BootConfig(
            BootConfig.Config(
                locker = BootConfig.Config.Locker("https://l/add", "https://l/get", "https://l/remove"),
                webViews = BootConfig.Config.Webviews("https://w/apps", "https://w/faces", "https://w/app"),
                notifications = BootConfig.Config.Notifications("https://n/icons"),
                links = BootConfig.Config.Links("https://a/me", "https://u/me"),
                cohorts = BootConfig.Config.Cohorts("https://c"),
            )
        )
    }

    private object ReversingCipher : SecretCipher {
        override fun encrypt(plaintext: String): String = plaintext.reversed()
        override fun decrypt(stored: String): DecryptResult = DecryptResult.Success(stored.reversed())
    }

    private companion object {
        const val UNRELATED = "unrelated_setting"
        val SIGN_IN_KEYS = listOf("account_token_key", "dev_token_key", "boot_config_url", "boot_config", "boot_config_fetched_at")
    }
}
