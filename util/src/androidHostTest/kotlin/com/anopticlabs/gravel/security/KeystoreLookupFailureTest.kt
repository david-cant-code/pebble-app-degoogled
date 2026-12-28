package com.anopticlabs.gravel.security

import coredevices.util.security.DecryptResult
import coredevices.util.security.KeystoreSecretCipher
import io.rebble.libpebblecommon.pebblekit.two.PebbleKitWatchIdentity
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.NoSuchAlgorithmException
import java.security.Provider
import java.security.Security
import java.security.UnrecoverableKeyException
import java.security.cert.Certificate
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A Keystore that loads and does not find the key; the two classes have the same lookup. */
class KeystoreLookupFailureTest {
    private val keystore = FailingKeystore()

    @BeforeTest
    fun install() {
        Security.addProvider(keystore)
    }

    // The load failure tests need a JVM without an Android Keystore.
    @AfterTest
    fun remove() {
        Security.removeProvider(keystore.name)
    }

    @Test
    fun decryptReportsATransientFailure() {
        assertEquals(DecryptResult.TransientFailure, KeystoreSecretCipher().decrypt("c3RvcmVk"))
        assertEquals(1, keystore.lookups)
    }

    // SDK_INT is 0 here, so this is the side before API 31; KeystoreSecretCipherTest has the other.
    @Test
    fun decryptKeepsAValueWhoseKeyMayExist() {
        keystore.throws = false
        assertEquals(DecryptResult.TransientFailure, KeystoreSecretCipher().decrypt("c3RvcmVk"))
        assertEquals(1, keystore.lookups)
    }

    @Test
    fun encryptGivesNothingAndAsksForNoNewKey() {
        assertNull(KeystoreSecretCipher().encrypt("token"))
        assertEquals(0, keystore.keysRequested)
        assertEquals(1, keystore.lookups)
    }

    @Test
    fun aCompanionGetsNoIdentifierAndNoNewKeyIsAskedFor() {
        assertNull(PebbleKitWatchIdentity().pseudonymFor("com.example.companion", "SERIAL"))
        assertEquals(0, keystore.keysRequested)
        assertEquals(1, keystore.lookups)
    }
}

/**
 * Says there is no such alias, and getKey throws or returns null. Android's Keystore says so and
 * throws from API 31 when its service answers with an error.
 */
private class FailingKeystore : Provider("AndroidKeyStore", 1.0, "") {
    var throws = true
    var lookups = 0
    var keysRequested = 0

    override fun getService(type: String, algorithm: String): Service? = when {
        type == "KeyStore" && algorithm == name -> service(type, algorithm) { Spi() }
        type == "KeyGenerator" -> service(type, algorithm) {
            keysRequested++
            throw NoSuchAlgorithmException("this Keystore makes no keys")
        }
        else -> null
    }

    private fun service(type: String, algorithm: String, create: () -> Any) =
        object : Service(this, type, algorithm, "none", null, null) {
            override fun newInstance(constructorParameter: Any?): Any = create()
        }

    private inner class Spi : KeyStoreSpi() {
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineContainsAlias(alias: String) = false
        override fun engineGetKey(alias: String, password: CharArray?): Key? {
            lookups++
            if (throws) throw UnrecoverableKeyException("the lookup failed")
            return null
        }

        override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String): Certificate? = null
        override fun engineGetCreationDate(alias: String): Date? = null
        override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String, cert: Certificate) = Unit
        override fun engineDeleteEntry(alias: String) = Unit
        override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
        override fun engineSize() = 0
        override fun engineIsKeyEntry(alias: String) = false
        override fun engineIsCertificateEntry(alias: String) = false
        override fun engineGetCertificateAlias(cert: Certificate): String? = null
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
    }
}
