package com.anopticlabs.gravel.pkjs

import android.os.Build
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.filters.MediumTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewFeature
import io.rebble.libpebblecommon.js.PKJSRunnerTests
import io.rebble.libpebblecommon.js.WebViewJsRunner
import io.rebble.libpebblecommon.js.createJsRunner
import io.rebble.libpebblecommon.js.stopWithinTimeout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/**
 * What a server and the page's own code learn about the phone from a watchapp session and from a settings page: the
 * browser string and the client hints, which the server asks for. On a WebView that is generic by itself those checks
 * pass without the change, but the one on service workers does not.
 */
@MediumTest
class WatchappUserAgentTest : PKJSRunnerTests(::createJsRunner) {

    private val requests = CopyOnWriteArrayList<Pair<String, List<String>>>()
    private lateinit var server: ServerSocket
    private val address get() = "http://localhost:${server.localPort}"
    private val context = InstrumentationRegistry.getInstrumentation().context
    private val seen = CompletableDeferred<String>()
    private val phone = listOf(Build.MODEL, Build.ID, "Android ${Build.VERSION.RELEASE};") +
        listOfNotNull(WebView.getCurrentWebViewPackage()?.versionName?.split('.')?.take(4)?.joinToString("."))

    @Before
    fun serve() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { socket.use(::answer) } }
            }
        }
    }

    @After
    fun stopServing() = server.close()

    private fun answer(socket: Socket) {
        val lines = generateSequence(socket.getInputStream().bufferedReader()::readLine).takeWhile { it.isNotEmpty() }.toList()
        val path = lines.first().split(" ")[1]
        requests += path to lines
        val body = when (path) {
            // The script is in the cache by then, so only its own requests need a network.
            "/frame" -> "<script>fetch('/service.js').then(r => r.text()).then(() => navigator.serviceWorker.register('/service.js'))" +
                ".then(() => parent.postMessage('registered', '*'), () => parent.postMessage('refused', '*'))</script>"
            "/service.js" -> "self.addEventListener('install', e => e.waitUntil(fetch('/from-service')));"
            else -> "ok"
        }
        socket.getOutputStream().write(
            (
                "HTTP/1.1 200 OK\r\nContent-Type: ${if (path.endsWith(".js")) "text/javascript\r\nCache-Control: max-age=600" else "text/html"}\r\n" +
                    "Content-Length: ${body.length}\r\nAccess-Control-Allow-Origin: *\r\nAccept-CH: $HINTS\r\nConnection: close\r\n\r\n$body"
                ).toByteArray(),
        )
    }

    @JavascriptInterface
    fun seen(value: String) {
        seen.complete(value)
    }

    /** Passes what the page and a worker of it read to the function [done], after a frame has tried a service worker. */
    private fun collect(done: String) = """(async function () {
        const hints = await navigator.userAgentData?.getHighEntropyValues(['model', 'platformVersion', 'fullVersionList', 'uaFullVersion']);
        const worker = await new Promise(done => {
            const source = "fetch('$address/from-worker').then(() => postMessage(navigator.userAgent))";
            new Worker(URL.createObjectURL(new Blob([source]))).onmessage = e => done(e.data);
        });
        await fetch('$address/from-page');
        await new Promise(done => { new WebSocket('${address.replace("http", "ws")}/from-socket').onclose = done; });
        const service = await new Promise(done => {
            window.addEventListener('message', e => done(e.data));
            const frame = document.createElement('iframe');
            frame.src = '$address/frame';
            document.documentElement.appendChild(frame);
        });
        $done([navigator.userAgent, worker, service, navigator.appVersion, JSON.stringify(hints)].join('\n'));
    })();"""

    private fun assertGeneric(read: String, vararg pages: String) {
        val generic = genericUserAgent(context)
        assertEquals(listOf(generic, generic, "refused"), read.lines().take(3))
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            val hints = Json.parseToJsonElement(read.lines().last()).jsonObject
            assertEquals(listOf("K", "10.0.0"), listOf("model", "platformVersion").map { hints.getValue(it).jsonPrimitive.content })
        }
        val paths = requests.map { it.first }
        assertTrue(paths.containsAll(pages.toList() + listOf("/from-page", "/from-worker", "/from-socket", "/frame")) && "/from-service" !in paths, "$paths")
        for (text in listOf(read) + requests.map { "$it" }) {
            for (trace in phone.filter { it !in generic }) assertTrue(trace !in text, "\"$trace\" in $text")
        }
    }

    @Test
    fun aSessionDoesNotNameThePhone() = runBlocking {
        val runner = makeRunner("", Uuid.random(), networkGranted = true) as WebViewJsRunner
        try {
            runner.start()
            withTimeout(10.seconds) { runner.readyState.first { it } }
            runner.evalWithResult("(function () { window.__read = ''; ${collect("(function (v) { window.__read = v; })")} return 0; })();")
            val read = withTimeout(15.seconds) {
                var value = ""
                while (value.isEmpty()) {
                    delay(20)
                    value = Json.decodeFromString<String>(runner.evalWithResult("window.__read;") as String)
                }
                value
            }
            assertGeneric(read)
        } finally {
            runner.stopWithinTimeout()
        }
    }

    @Test
    fun aSettingsPageDoesNotNameThePhone() = runBlocking {
        val loaded = CompletableDeferred<Unit>()
        val view = withContext(Dispatchers.Main) {
            WebView(context).also {
                // The view as the settings screen's factory makes it, then the string as the library sets it.
                WatchappBrowserData.useSettingsProfile(it)
                it.useGenericUserAgent()
                it.settings.userAgentString = genericUserAgent(context)
                it.settings.javaScriptEnabled = true
                it.addJavascriptInterface(this@WatchappUserAgentTest, "test")
                it.webViewClient = object : WebViewClient() {
                    // The second page's own request carries the hints the first one asked for.
                    override fun onPageFinished(view: WebView, url: String) {
                        if (url.endsWith("/first")) view.loadUrl("$address/second") else loaded.complete(Unit)
                    }
                }
                it.loadUrl("$address/first")
            }
        }
        try {
            withTimeout(10.seconds) { loaded.await() }
            withContext(Dispatchers.Main) { view.evaluateJavascript(collect("test.seen"), null) }
            assertGeneric(withTimeout(15.seconds) { seen.await() }, "/first", "/second")
        } finally {
            withContext(Dispatchers.Main) {
                WatchappBrowserData.settingsScreenOpened()
                WatchappBrowserData.settingsScreenClosed(listOf(view))
            }
        }
    }

    private companion object {
        const val HINTS = "Sec-CH-UA-Model, Sec-CH-UA-Platform-Version, Sec-CH-UA-Full-Version, Sec-CH-UA-Full-Version-List"
    }
}
