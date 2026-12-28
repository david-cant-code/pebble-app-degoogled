package com.anopticlabs.gravel.pkjs

import com.multiplatform.webview.request.WebRequest
import com.multiplatform.webview.request.WebRequestInterceptResult
import com.multiplatform.webview.web.WebViewNavigator
import coredevices.pebble.ui.SettingsRequestInterceptor
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SettingsPageCloseTest {
    /** Requests [urls] at once, as a double tap does, and returns the verdicts and what the screen was told. */
    private fun TestScope.request(vararg urls: String): Pair<List<WebRequestInterceptResult>, List<String>> {
        val told = mutableListOf<String>()
        val interceptor = SettingsRequestInterceptor(onError = { told += "no data" }, scope = this) { told += it }
        val navigator = WebViewNavigator(this)
        val verdicts = urls.map { url ->
            interceptor.onInterceptUrlRequest(WebRequest(url, mutableMapOf(), true, false, "GET"), navigator)
        }
        advanceUntilIdle()
        return verdicts to told
    }

    private val reject = WebRequestInterceptResult.Reject

    @Test
    fun aSecondCloseIsRejectedAndNotReported() = runTest {
        assertEquals(listOf(reject, reject) to listOf("one"), request("pebblejs://close#one", "pebblejs://close#two"))
    }

    @Test
    fun aCloseWithoutDataIsAlsoTheOnlyOne() = runTest {
        assertEquals(listOf(reject, reject) to listOf("no data"), request("pebblejs://close", "pebblejs://close#one"))
        assertEquals(listOf(reject, reject) to listOf("one"), request("pebblejs://close#one", "pebblejs://close"))
    }

    @Test
    fun dataThatCannotBeDecodedIsReportedAsItCame() = runTest {
        for (data in listOf("100%", "%u00e9", "50% off")) {
            assertEquals(listOf(reject) to listOf(data), request("pebblejs://close#$data"))
        }
        assertEquals(listOf(reject) to listOf("100%"), request("pebblejs://close#100%25"))
    }

    @Test
    fun anotherLinkBeforeTheCloseIsAllowedAndDoesNotCount() = runTest {
        assertEquals(
            listOf(WebRequestInterceptResult.Allow, reject) to listOf("one"),
            request("https://example.com/next", "pebblejs://close#one"),
        )
    }
}
