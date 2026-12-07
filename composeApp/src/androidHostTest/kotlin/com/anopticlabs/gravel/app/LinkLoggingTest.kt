package com.anopticlabs.gravel.app

import kotlin.test.Test
import kotlin.test.assertEquals

class LinkLoggingTest {
    @Test
    fun aLinkKeepsOnlyItsSchemeAndHost() {
        assertEquals(
            "pebble://custom-boot-config-url",
            linkForLog("pebble://custom-boot-config-url/https%3A%2F%2Fboot.example%2F%3Faccess_token%3Dsecret%26t%3D1"),
        )
        assertEquals("https://cloud.example", linkForLog("https://cloud.example/githubAuth?code=secret&state=s#frag"))
    }

    @Test
    fun aLinkWithoutASchemeLogsNoneOfItsText() {
        assertEquals("(no scheme)", linkForLog("relative/path?access_token=SECRET&u=http://x"))
        assertEquals("(no scheme)", linkForLog("path?access_token=SECRET"))
        assertEquals("(no scheme)", linkForLog("1x://host/secret"))
    }

    @Test
    fun controlCharactersInAHostStayEncoded() {
        assertEquals("pebble://%0D%0Afake%20line", linkForLog("pebble://%0D%0Afake%20line/x"))
    }

    @Test
    fun noLinkSaysSo() {
        assertEquals("(no link)", linkForLog(null))
    }

    @Test
    fun aTypedRouteIsLoggedAsItself() {
        assertEquals("Route(id=7)", routeForLog(Route(7)))
    }

    private data class Route(val id: Int)
}
