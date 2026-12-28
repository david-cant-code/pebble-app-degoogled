package com.anopticlabs.gravel.security

import coredevices.util.security.DecryptResult
import coredevices.util.security.KeystoreSecretCipher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The JVM has no Android Keystore, so its load fails here. */
class KeystoreLoadFailureTest {
    private val cipher = KeystoreSecretCipher()

    @Test
    fun encryptGivesNothing() {
        assertNull(cipher.encrypt("token"))
    }

    @Test
    fun decryptReportsATransientFailure() {
        assertEquals(DecryptResult.TransientFailure, cipher.decrypt("c3RvcmVk"))
    }
}
