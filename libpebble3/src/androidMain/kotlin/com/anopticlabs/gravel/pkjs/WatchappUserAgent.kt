package com.anopticlabs.gravel.pkjs

import android.content.Context
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import co.touchlab.kermit.Logger
import java.io.ByteArrayInputStream

private const val ANDROID_VERSION = "10"
private const val MODEL = "K"

/**
 * The browser string for watchapp pages: [default] without the phone's model, Android version and build, and with only
 * the major version of the WebView. The form is the one Chromium has for a WebView that hides them (153.0.8010.11,
 * aw_content_browser_client.cc, GetUserAgent).
 */
fun genericUserAgent(default: String): String {
    val chrome = Regex("""Chrome/(\d+)""").find(default)?.let { " Chrome/${it.groupValues[1]}.0.0.0" }.orEmpty()
    val mobile = if (" Mobile" in default) " Mobile" else ""
    return "Mozilla/5.0 (Linux; Android $ANDROID_VERSION; $MODEL; wv) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Version/4.0$chrome$mobile Safari/537.36"
}

fun genericUserAgent(context: Context): String = genericUserAgent(WebSettings.getDefaultUserAgent(context))

/**
 * Gives the view's pages [genericUserAgent] and client hints that say the same, and refuses the requests of service
 * workers in the view's profile, which have the WebView's own string (Chromium 153.0.8010.11, service_worker_version.cc,
 * ServiceWorkerVersion::StartWorkerInternal), for as long as the process lives. Call after the profile is set and before
 * a page loads.
 */
fun WebView.useGenericUserAgent() {
    settings.userAgentString = genericUserAgent(context)
    val serviceWorkers = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        WebViewCompat.getProfile(this).serviceWorkerController
    } else {
        ServiceWorkerController.getInstance()
    }
    // Two layers: the client refuses a script from the cache too (WatchappUserAgentTest), the block stops network loads.
    serviceWorkers.setServiceWorkerClient(RefuseServiceWorkers)
    serviceWorkers.serviceWorkerWebSettings.blockNetworkLoads = true
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
    // The builders throw on values some WebView might report, such as a blank version.
    runCatching { WebSettingsCompat.setUserAgentMetadata(settings, genericHints(WebSettingsCompat.getUserAgentMetadata(settings))) }
        .onFailure { Logger.withTag("WatchappUserAgent").e(it) { "Could not set the client hints" } }
}

private object RefuseServiceWorkers : ServiceWorkerClient() {
    override fun shouldInterceptRequest(request: WebResourceRequest) =
        WebResourceResponse("text/plain", null, 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
}

private fun genericHints(default: UserAgentMetadata): UserAgentMetadata = UserAgentMetadata.Builder(default)
    .setBrandVersionList(
        default.brandVersionList.map {
            UserAgentMetadata.BrandVersion.Builder(it).setFullVersion("${it.majorVersion}.0.0.0").build()
        },
    )
    .setFullVersion("${default.fullVersion.orEmpty().substringBefore('.')}.0.0.0")
    .setPlatformVersion("$ANDROID_VERSION.0.0")
    .setModel(MODEL)
    .setArchitecture("")
    .setBitness(UserAgentMetadata.BITNESS_DEFAULT)
    .build()
