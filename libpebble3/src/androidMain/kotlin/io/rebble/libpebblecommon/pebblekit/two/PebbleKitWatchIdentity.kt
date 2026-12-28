package io.rebble.libpebblecommon.pebblekit.two

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import co.touchlab.kermit.Logger
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * Per-package pseudonymous identifiers for watches on the PebbleKit 2 surface.
 *
 * The watch serial is a permanent hardware identifier, so the provider's rows and the
 * session's calls into a companion's listener give each package a different, stable identifier for
 * the same watch instead, and so do the sender's results unless the request named the watch.
 *
 * Derived with HMAC-SHA256 under a key that never leaves the Android Keystore, so the mapping is
 * not reversible by a caller and cannot be recomputed off-device even given a full copy of app
 * storage.
 *
 * The Keystore access pattern here has a structural twin in the util module's
 * KeystoreSecretCipher, which this module cannot depend on. A fix to the Keystore handling in
 * either file almost certainly applies to both.
 */
class PebbleKitWatchIdentity {

    // Lazy, so a Keystore that fails to load is caught in pseudonymFor.
    private val keyStore: KeyStore by lazy { KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) } }

    // Key creation is not atomic, and concurrent binder calls from different companions can
    // reach it together, which would otherwise race two keys into the same alias and change
    // every previously issued pseudonym.
    private val keyLock = Any()

    // From API 31 a failed lookup throws, so no new key takes the saved one's place; before that
    // one still can (KeystoreSecretCipher.existingKey).
    private fun getOrCreateKey(): SecretKey = synchronized(keyLock) {
        keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, ANDROID_KEYSTORE)
                .run {
                    init(
                        KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN).build()
                    )
                    generateKey()
                }
    }

    /**
     * Returns null rather than falling back to the serial: a package that gets no identifier, or
     * no call from a session, is a degraded response, whereas one that gets the real serial is the
     * exact disclosure this class exists to prevent.
     */
    fun pseudonymFor(packageName: String, serial: String): String? = runCatching {
        val mac = Mac.getInstance(MAC_ALGORITHM)
        mac.init(getOrCreateKey())
        mac.update(packageName.encodeToByteArray())
        // Domain separator, so ("a.b", "cd") and ("a", "bcd") cannot collide onto one identifier.
        mac.update(0)
        mac.update(serial.encodeToByteArray())
        mac.doFinal().take(ID_BYTES).joinToString("") { byte ->
            (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
    }.onFailure { logger.e(it) { "Could not derive a watch identifier" } }.getOrNull()

    /**
     * Maps an identifier supplied by [callingPackage] back to a real serial.
     *
     * Real serials are also accepted. Emitting them is what leaks, and a caller that already
     * holds one learns nothing by passing it back, so rejecting them would break existing
     * integrations for no gain.
     */
    fun resolveSerial(
        callingPackage: String,
        identifier: String,
        connectedSerials: List<String>,
    ): String? {
        if (identifier in connectedSerials) return identifier
        return connectedSerials.firstOrNull { pseudonymFor(callingPackage, it) == identifier }
    }

    private companion object {
        val logger = Logger.withTag("PebbleKitWatchIdentity")

        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "gravel_pebblekit_watch_id_v1"
        const val MAC_ALGORITHM = "HmacSHA256"

        /** 128 bits of a SHA-256 MAC: collision risk is negligible for a handful of watches. */
        const val ID_BYTES = 16
    }
}
