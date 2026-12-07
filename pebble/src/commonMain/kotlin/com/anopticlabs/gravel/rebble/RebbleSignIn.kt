package com.anopticlabs.gravel.rebble

import com.russhwolf.settings.Settings
import coredevices.pebble.account.BootConfig
import coredevices.pebble.account.BootConfigProvider
import coredevices.pebble.account.PebbleAccount
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The Rebble account `watchModule` binds: signed out, and a token handed to it is dropped. */
object SignedOutPebbleAccount : PebbleAccount {
    override val loggedIn: StateFlow<String?> = MutableStateFlow<String?>(null).asStateFlow()
    override val devToken: StateFlow<String?> = MutableStateFlow<String?>(null).asStateFlow()

    override suspend fun setToken(token: String?, bootUrl: String?) {}

    override suspend fun setDevPortalId() {}
}

/** The boot config `watchModule` binds: there is none, and a URL handed to it is dropped. */
object NoBootConfig : BootConfigProvider {
    override suspend fun setUrl(url: String?) {}

    override fun getUrl(): String? = null

    override suspend fun getBootConfig(): BootConfig? = null
}

// The keys RealPebbleAccount and RealBootConfigProvider store sign-in data under.
private val signInKeys = listOf(
    "account_token_key",
    "dev_token_key",
    "boot_config_url",
    "boot_config",
    "boot_config_fetched_at",
)

/**
 * When [settings] holds Rebble sign-in data an earlier version stored, calls [beforeDeleting], runs [emptyLogCopies] and
 * then deletes that data, whether or not [emptyLogCopies] succeeded. Returns null when there was none, else what
 * [emptyLogCopies] returned.
 */
suspend fun removeRebbleSignIn(
    settings: Settings,
    beforeDeleting: () -> Unit = {},
    emptyLogCopies: suspend () -> Boolean,
): Boolean? {
    if (signInKeys.none { settings.hasKey(it) }) return null
    beforeDeleting()
    try {
        return emptyLogCopies()
    } finally {
        signInKeys.forEach { settings.remove(it) }
    }
}
