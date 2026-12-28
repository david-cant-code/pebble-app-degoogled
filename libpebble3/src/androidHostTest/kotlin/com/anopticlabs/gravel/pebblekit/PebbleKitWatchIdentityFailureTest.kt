package com.anopticlabs.gravel.pebblekit

import io.rebble.libpebblecommon.pebblekit.two.PebbleKitWatchIdentity
import kotlin.test.Test
import kotlin.test.assertNull

/** The JVM has no Android Keystore, so its load fails here. */
class PebbleKitWatchIdentityFailureTest {
    @Test
    fun aKeystoreThatDoesNotLoadGivesNoIdentifier() {
        assertNull(PebbleKitWatchIdentity().pseudonymFor("com.example.companion", "SERIAL"))
    }
}
