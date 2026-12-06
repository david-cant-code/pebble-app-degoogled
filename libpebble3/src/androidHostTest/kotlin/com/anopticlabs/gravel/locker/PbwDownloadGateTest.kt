package com.anopticlabs.gravel.locker

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondOk
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.uuid.Uuid

class PbwDownloadGateTest {

    @Test
    fun googleStorageLinksAreRecognizedByHost() {
        val onGoogle = listOf(
            "https://storage.googleapis.com/rebble-pbws/pbw/6b0c1e0cd0da320009f239ac.pbw",
            "https://rebble-pbws.storage.googleapis.com/pbw/6b0c1e0cd0da320009f239ac.pbw",
            "https://commondatastorage.googleapis.com/rebble-pbws/pbw/a.pbw",
            "https://rebble-pbws.commondatastorage.googleapis.com/pbw/a.pbw",
            "https://storage.cloud.google.com/rebble-pbws/pbw/a.pbw",
            "https://www.googleapis.com/download/storage/v1/b/rebble-pbws/o/a.pbw?alt=media",
            "https://www.googleapis.com/storage/v1/b/rebble-pbws/o/a.pbw",
            "https://www.googleapis.com/download/../storage/v1/b/rebble-pbws/o/a.pbw",
            "https://xn--storage-.googleapis.com/rebble-pbws/pbw/a.pbw",
            "https://b.XN--storage-.googleapis.com/pbw/a.pbw",
            "https://storage%2Egoogleapis.com/rebble-pbws/pbw/a.pbw",
            "https://\uFF53torage.googleapis.com/rebble-pbws/pbw/a.pbw",
            "https://STORAGE.GoogleAPIs.com/rebble-pbws/pbw/a.pbw",
            "https://storage.googleapis.com./rebble-pbws/pbw/a.pbw",
            "http://storage.googleapis.com/a.pbw",
        )
        val elsewhere = listOf(
            "https://pebble-appstore-backend.example.r2.cloudflarestorage.com/a.pbw",
            "https://storage.googleapis.com.example.org/a.pbw",
            "https://evilstorage.googleapis.com.example.org/a.pbw",
            "https://example.org/storage.googleapis.com/a.pbw",
            "",
        )
        assertEquals(onGoogle, onGoogle.filter(::isOnGoogleStorage))
        assertEquals(emptyList(), elsewhere.filter(::isOnGoogleStorage))
    }

    @Test
    fun withNoGateBoundGoogleStorageIsRefusedAndOtherHostsAreNot() = runTest {
        val app = Uuid.random()
        assertEquals(false, UnboundPbwDownloadGate.mayDownload("https://storage.googleapis.com/b/a.pbw", app, "App"))
        assertEquals(true, UnboundPbwDownloadGate.mayDownload("https://files.example.org/a.pbw", app, "App"))
    }

    @Test
    fun theGateIsAskedAtEachRedirectAndARefusalStopsThere() = runTest {
        val app = Uuid.random() to "Weather Face"
        val asked = mutableListOf<Pair<String, Pair<Uuid, String>>>()
        val sent = mutableListOf<String>()
        val gate = PbwDownloadGate { url, appId, title -> asked += url to (appId to title); UnboundPbwDownloadGate.mayDownload(url, appId, title) }
        fun client(redirectTo: String) = HttpClient(
            MockEngine { request ->
                sent += request.url.host
                if (request.url.host == "files.example.org") {
                    respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, redirectTo))
                } else {
                    respondOk()
                }
            },
        ) { install(askGateOnEveryHop(gate)) }

        assertFailsWith<PbwDownloadRefused> {
            client("https://storage.googleapis.com/b/a.pbw").get("https://files.example.org/a.pbw") { attributes.put(PbwRequestApp, app) }
        }
        assertEquals(listOf("files.example.org"), sent)
        assertEquals(listOf("https://files.example.org/a.pbw" to app, "https://storage.googleapis.com/b/a.pbw" to app), asked)

        sent.clear()
        client("https://other.example.net/a.pbw").get("https://files.example.org/a.pbw") { attributes.put(PbwRequestApp, app) }
        assertEquals(listOf("files.example.org", "other.example.net"), sent)
    }
}
