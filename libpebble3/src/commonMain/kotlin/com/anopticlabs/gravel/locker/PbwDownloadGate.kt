package com.anopticlabs.gravel.locker

import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.SendingRequest
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.parseUrl
import io.ktor.util.AttributeKey
import kotlin.uuid.Uuid

/**
 * Asked before a store app's file is downloaded, for the link and for each redirect from it; the embedding app knows
 * which stores the user has turned on, libpebble3 does not.
 */
fun interface PbwDownloadGate {
    /** False refuses downloading [url], the file of the app [appId] titled [title]. */
    suspend fun mayDownload(url: String, appId: Uuid, title: String): Boolean
}

/** Where the embedding app binds no gate: files on Google's storage are refused. */
object UnboundPbwDownloadGate : PbwDownloadGate {
    override suspend fun mayDownload(url: String, appId: Uuid, title: String): Boolean = !isOnGoogleStorage(url)
}

/** Whether [url]'s host is one of the Google storage hosts listed here or a bucket subdomain of one. */
fun isOnGoogleStorage(url: String): Boolean {
    val host = matchableHost(parseUrl(url)?.host ?: return false) ?: return true
    return host in GOOGLE_STORAGE_HOSTS || BUCKET_HOSTS.any { host.endsWith(".$it") }
}

/**
 * [host] lowercased without a trailing dot, or null (which the checks count as a match) when it holds a '%', a
 * non-ASCII character or an xn-- label: the OkHttp engine turns those into another host before connecting (okhttp-jvm
 * 5.3.2, HttpUrl.Builder.parse: percentDecode, then toCanonicalHost and its IDN round trip).
 */
fun matchableHost(host: String): String? {
    if (host.any { it == '%' || it.code > 127 }) return null
    val lower = host.lowercase().trimEnd('.')
    return lower.takeIf { h -> h.split('.').none { it.startsWith("xn--") } }
}

private val BUCKET_HOSTS = listOf("storage.googleapis.com", "commondatastorage.googleapis.com")
private val GOOGLE_STORAGE_HOSTS = BUCKET_HOSTS + listOf("storage.cloud.google.com", "www.googleapis.com")

/** The app a PBW request downloads, which every request [askGateOnEveryHop] sees must carry. */
internal val PbwRequestApp = AttributeKey<Pair<Uuid, String>>("PbwRequestApp")

internal class PbwDownloadRefused : Exception("PBW download refused")

/**
 * Asks [gate] before every request the client sends, each redirect included: ktor-client-core 3.5.1 runs SendingRequest
 * on HttpSendPipeline.State, which HttpSend's sender executes for each request HttpRedirect sends.
 */
internal fun askGateOnEveryHop(gate: PbwDownloadGate): ClientPlugin<Unit> = createClientPlugin("PbwDownloadGate") {
    on(SendingRequest) { request, _ ->
        val (appId, title) = request.attributes[PbwRequestApp]
        if (!gate.mayDownload(request.url.buildString(), appId, title)) throw PbwDownloadRefused()
    }
}
