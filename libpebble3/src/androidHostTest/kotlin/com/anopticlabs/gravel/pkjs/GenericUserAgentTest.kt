package com.anopticlabs.gravel.pkjs

import org.junit.Test
import kotlin.test.assertEquals

class GenericUserAgentTest {
    private val generic = "Mozilla/5.0 (Linux; Android 10; K; wv) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Version/4.0 Chrome/153.0.0.0 Mobile Safari/537.36"

    @Test
    fun aPhonesModelVersionAndBuildAreReplaced() {
        assertEquals(
            generic,
            genericUserAgent(
                "Mozilla/5.0 (Linux; Android 15; Pixel 3a Build/BP1A.250505.005; wv) AppleWebKit/537.36 (KHTML, like Gecko) " +
                    "Version/4.0 Chrome/153.0.8010.36 Mobile Safari/537.36",
            ),
        )
    }

    @Test
    fun aGenericStringStaysAsItIs() = assertEquals(generic, genericUserAgent(generic))

    @Test
    fun aTabletStaysWithoutMobile() {
        assertEquals(
            generic.replace(" Mobile", ""),
            genericUserAgent("Mozilla/5.0 (Linux; Android 14; SM-X710 Build/UP1A; wv) Version/4.0 Chrome/153.0.1.2 Safari/537.36"),
        )
    }

    @Test
    fun aStringOfAnotherFormGivesNothingAway() {
        assertEquals(
            generic.replace(" Chrome/153.0.0.0", "").replace(" Mobile", ""),
            genericUserAgent("VendorView/1.2 (Pixel 3a; BP1A.250505.005)"),
        )
    }
}
