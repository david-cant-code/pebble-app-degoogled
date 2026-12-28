package com.anopticlabs.gravel.pkjs

import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.filters.MediumTest
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProfileStore
import androidx.webkit.WebStorageCompat
import io.rebble.libpebblecommon.js.PKJSRunnerTests
import io.rebble.libpebblecommon.js.WebViewJsRunner
import io.rebble.libpebblecommon.js.createJsRunner
import io.rebble.libpebblecommon.js.stopWithinTimeout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** What the WebView keeps from one watchapp's code or settings page for the next. */
@MediumTest
class WatchappBrowserDataTest : PKJSRunnerTests(::createJsRunner) {

    private class Request(val path: String, val cookies: String)

    private val requests = CopyOnWriteArrayList<Request>()
    private lateinit var server: ServerSocket
    private val address get() = "http://localhost:${server.localPort}"
    private val openPages = mutableListOf<WebView>()
    private val saved = CompletableDeferred<String>()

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
    fun tearDown() = runBlocking {
        openPages.toList().forEach { closeSettingsPage(it) }
        withContext(Dispatchers.Main) {
            WatchappBrowserData.settingsScreenOpened()
            WatchappBrowserData.settingsScreenClosed(emptyList())
        }
        awaitCleared()
        server.close()
    }

    private fun answer(socket: Socket) {
        val lines = generateSequence(socket.getInputStream().bufferedReader()::readLine).takeWhile { it.isNotEmpty() }.toList()
        val path = lines.first().split(" ")[1]
        requests += Request(path, lines.firstOrNull { it.startsWith("Cookie:", ignoreCase = true) }?.substringAfter(": ").orEmpty())
        val body = if (path == "/page") PAGE else "ok"
        // Not on /favicon.ico, which an open page can ask for after a clear.
        val cookies = if (path != "/page" && path != "/first") "" else
            "Set-Cookie: plain=1; Max-Age=86400\r\nSet-Cookie: kept=1; Max-Age=86400; SameSite=None; Secure; Partitioned\r\n"
        socket.getOutputStream().write(
            ("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${body.length}\r\n${cookies}Connection: close\r\n\r\n$body")
                .toByteArray(),
        )
    }

    private fun cookiesSentTo(path: String) = requests.filter { it.path == path }.map { it.cookies }

    private suspend fun <T> inSession(networkGranted: Boolean = true, app: Uuid = Uuid.random(), block: suspend (WebViewJsRunner) -> T): T {
        val runner = makeRunner("", app, networkGranted = networkGranted) as WebViewJsRunner
        try {
            runner.start()
            withTimeout(10.seconds) { runner.readyState.first { it } }
            return block(runner)
        } finally {
            runner.stopWithinTimeout()
        }
    }

    private fun decoded(result: Any?) = Json.parseToJsonElement(result as String).jsonPrimitive.content

    /** Runs the body of an async function that returns a string. */
    private suspend fun WebViewJsRunner.async(body: String): String {
        evalWithResult(
            "(function () { window.__result = 'pending'; (async function () { $STORAGE $body })()" +
                ".then(function (r) { window.__result = r; }, function (e) { window.__result = 'failed: ' + e; }); return 0; })();",
        )
        return withTimeout(10.seconds) {
            var result = "pending"
            while (result == "pending") {
                delay(20)
                result = decoded(evalWithResult("window.__result;"))
            }
            result
        }
    }

    /** A page in the settings profile with nothing cleared around it. */
    private suspend fun loadPage(): WebView {
        val loaded = CompletableDeferred<Unit>()
        val view = withContext(Dispatchers.Main) {
            WebView(InstrumentationRegistry.getInstrumentation().context).also {
                WatchappBrowserData.useSettingsProfile(it)
                it.settings.javaScriptEnabled = true
                it.settings.domStorageEnabled = true
                it.addJavascriptInterface(this@WatchappBrowserDataTest, "test")
                it.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        loaded.complete(Unit)
                    }
                }
                it.loadUrl("$address/page")
            }
        }
        withTimeout(10.seconds) { loaded.await() }
        return view
    }

    /** As the settings screen does it. */
    private suspend fun openSettingsPage(): WebView {
        withContext(Dispatchers.Main) { WatchappBrowserData.settingsScreenOpened() }
        return try {
            assertTrue(WatchappBrowserData.clearEarlierSettingsPages())
            loadPage().also { openPages += it }
        } catch (e: Throwable) {
            closeSettingsPage()
            throw e
        }
    }

    private suspend fun closeSettingsPage(vararg pages: WebView) {
        openPages -= pages.toSet()
        withContext(Dispatchers.Main) { WatchappBrowserData.settingsScreenClosed(pages.toList()) }
    }

    private suspend fun awaitCleared(within: Duration = 5.seconds) =
        withTimeout(within) { while (settingsPageCookies().isNotEmpty()) delay(20) }

    @JavascriptInterface
    fun save(value: String) {
        saved.complete(value)
    }

    private suspend fun settingsPageCookies(): String = withContext(Dispatchers.Main) {
        ProfileStore.getInstance().getProfile("watchapp_settings")?.cookieManager?.getCookie(address).orEmpty()
    }

    private suspend fun WebView.js(script: String): String = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont -> evaluateJavascript(script) { cont.resume(decoded(it)) } }
    }

    @Test
    fun theNextAppFindsNothingAnEarlierAppLeft() = runBlocking {
        val everything = "database:mine cache:mine websql:mine"
        val nothing = "database:none cache:none websql:none"
        inSession { runner ->
            // Chromium 133 still has Web SQL on this page, 153 does not.
            val hasWebSql = decoded(runner.evalWithResult("typeof openDatabase;")) == "function"
            val expected = if (hasWebSql) everything else everything.replace("websql:mine", "websql:none")
            assertEquals(expected, runner.async("$SAVE return await saved();"))
            // The answer to the first request sets the cookie, which the second one carries.
            repeat(2) { runner.async("return await get('$address/first');") }
        }
        assertEquals(listOf("", "kept=1"), cookiesSentTo("/first"))
        inSession { runner ->
            assertEquals(nothing, runner.async("return await saved();"))
            runner.async("return await get('$address/second');")
        }
        assertEquals(listOf(""), cookiesSentTo("/second"))
    }

    @Test
    fun withoutDeleteBrowsingDataTheSessionsDatabaseGoesAndItsLocalStorageStays() = runBlocking {
        inSession { runner ->
            runner.async("$SAVE return await saved();")
            runner.eval("localStorage.mine = 'kept';")
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont -> WatchappBrowserData.clearSessionOrigin { cont.resume(Unit) } }
            }
            withTimeout(5.seconds) { while (!runner.async("return await saved();").startsWith("database:none ")) delay(50) }
            assertEquals("kept", decoded(runner.evalWithResult("'' + localStorage.mine;")))
        }
    }

    // As after a process death with the page open.
    @Test
    fun aSettingsPageFindsNothingAnUnclosedOneLeft() = runBlocking {
        val unclosed = loadPage()
        assertEquals("left", unclosed.js("localStorage.setItem('left', 'left'); localStorage.getItem('left')"))
        withContext(Dispatchers.Main) { unclosed.destroy() }
        assertEquals("null", openSettingsPage().js("window.atFirst"))
        assertEquals(listOf("", ""), cookiesSentTo("/page"))
    }

    // Two taps on the Settings button open two screens, and the first closes under the second.
    @Test
    fun closingOnePageLeavesAnotherOpenOnesLocalStorage() = runBlocking {
        val first = openSettingsPage()
        val second = openSettingsPage()
        second.js("localStorage.setItem('left', 'typed'); ''")
        closeSettingsPage(first)
        delay(2.seconds)
        assertEquals("typed", second.js("'' + localStorage.getItem('left')"))
        closeSettingsPage(second)
        awaitCleared()
    }

    @Test
    fun aSecondScreenWaitsForTheClearOfTheFirst() = aSecondScreenWaits(firstIsLeft = false)

    @Test
    fun aSecondScreenWaitsForTheClearOfAFirstOneThatWasLeft() = aSecondScreenWaits(firstIsLeft = true)

    // Clears of one profile run one after the other, so the test's own ends before the first screen's.
    private fun aSecondScreenWaits(firstIsLeft: Boolean) = runBlocking {
        val finished = CopyOnWriteArrayList<String>()
        try {
            withContext(Dispatchers.Main) {
                val profile = ProfileStore.getInstance().getOrCreateProfile("watchapp_settings")
                WebStorageCompat.deleteBrowsingData(profile.webStorage) { finished += "clear" }
                WatchappBrowserData.settingsScreenOpened()
                val first = launch(start = CoroutineStart.UNDISPATCHED) { WatchappBrowserData.clearEarlierSettingsPages() }
                WatchappBrowserData.settingsScreenOpened()
                if (firstIsLeft) first.cancel()
                WatchappBrowserData.clearEarlierSettingsPages()
                finished += "second screen"
            }
            assertEquals(listOf("clear", "second screen"), finished)
        } finally {
            repeat(2) { closeSettingsPage() }
        }
    }

    @Test
    fun aSecondScreenClearsForItselfWhenTheClearOfTheFirstDidNotFinish() = runBlocking {
        val limit = WatchappBrowserData.clearTimeout
        var screens = 0
        suspend fun openScreen() = withContext(Dispatchers.Main) { WatchappBrowserData.settingsScreenOpened(); screens++ }
        try {
            openScreen()
            // Waits for a clear an earlier test left; no other starts while a screen is open.
            assertTrue(WatchappBrowserData.clearEarlierSettingsPages())
            WatchappBrowserData.clearTimeout = 1.milliseconds
            assertFalse(WatchappBrowserData.clearEarlierSettingsPages())
            WatchappBrowserData.clearTimeout = limit
            // Queued behind the clear that was given up on, so the cookie below is newer than both.
            withContext(Dispatchers.Main) {
                val profile = ProfileStore.getInstance().getOrCreateProfile("watchapp_settings")
                suspendCancellableCoroutine { cont -> WebStorageCompat.deleteBrowsingData(profile.webStorage) { cont.resume(Unit) } }
            }
            val page = loadPage()
            withContext(Dispatchers.Main) { page.destroy() }
            assertTrue("plain=1" in settingsPageCookies(), "the page left no cookie to clear")

            openScreen()
            assertTrue(WatchappBrowserData.clearEarlierSettingsPages())
            assertEquals("", settingsPageCookies())
        } finally {
            WatchappBrowserData.clearTimeout = limit
            repeat(screens) { closeSettingsPage() }
        }
    }

    @Test
    fun aScreenOpenedWhileAClosedPageIsStillBusyFindsNothing() = runBlocking {
        val page = openSettingsPage()
        assertTrue("plain=1" in settingsPageCookies(), "the page left no cookie to clear")
        withContext(Dispatchers.Main) { page.evaluateJavascript(busyFor(2.seconds), null) }
        closeSettingsPage(page)
        withContext(Dispatchers.Main) { WatchappBrowserData.settingsScreenOpened() }
        try {
            assertTrue(WatchappBrowserData.clearEarlierSettingsPages())
            assertEquals("", settingsPageCookies())
        } finally {
            closeSettingsPage()
        }
    }

    @Test
    fun aSaveQueuedBeforeTheCloseStillRuns() = runBlocking {
        val page = openSettingsPage()
        page.js("localStorage.setItem('left', 'typed'); ''")
        withContext(Dispatchers.Main) {
            page.evaluateJavascript(busyFor(1.seconds), null)
            page.evaluateJavascript("test.save('' + localStorage.getItem('left'))", null)
        }
        closeSettingsPage(page)
        assertEquals("typed", withTimeout(5.seconds) { saved.await() })
    }

    @Test
    fun aPageTooBusyToFinishIsClosedAnyway() = runBlocking {
        val page = openSettingsPage()
        withContext(Dispatchers.Main) { page.evaluateJavascript(busyFor(9.seconds), null) }
        closeSettingsPage(page)
        try {
            awaitCleared(within = 6.seconds)
        } finally {
            // The busy script holds the renderer that later tests' pages share.
            delay(4.seconds)
        }
    }

    @Test
    fun clearingSettingsPagesLeavesTheRunningSessionsLocalStorage() = runBlocking {
        val app = Uuid.random()
        inSession(app = app) { runner ->
            withTimeout(5.seconds) { while (runner.evalWithResult("window.__localStorageShimmed === true;") != "true") delay(20) }
            // By property, which only the save at the session's end stores.
            runner.eval("localStorage.mine = 'kept';")
            closeSettingsPage(openSettingsPage())
            awaitCleared()
            closeSettingsPage(openSettingsPage())
            awaitCleared()
            delay(300)
            assertEquals("kept", decoded(runner.evalWithResult("'' + localStorage.mine;")))
        }
        assertEquals("kept", inSession(app = app) { decoded(it.evalWithResult("'' + localStorage.getItem('mine');")) })
    }

    @Test
    fun thePagesOfAClosedScreenStopRunning() = runBlocking {
        val pages = arrayOf(openSettingsPage(), loadPage())
        pages.forEachIndexed { i, page ->
            page.js("setInterval(function () { fetch('/ping$i'); }, 50); ''")
            withTimeout(5.seconds) { while (cookiesSentTo("/ping$i").size < 3) delay(20) }
        }
        closeSettingsPage(*pages)
        delay(500)
        val atClose = requests.size
        delay(1.seconds)
        assertEquals(atClose, requests.size)
    }

    // Repeated, because a clear that comes too early loses the race only about every second time.
    @Test
    fun closingASettingsPageClearsWhatItStoredUntilTheEnd() = runBlocking {
        repeat(6) {
            val page = openSettingsPage()
            assertTrue("plain=1" in settingsPageCookies(), "the page left no cookie to clear")
            page.js("setInterval(function () { localStorage.setItem('left', 'left'); }, 1); ''")
            closeSettingsPage(page)
            awaitCleared()
            val next = loadPage()
            assertEquals("null", next.js("window.atFirst"))
            withContext(Dispatchers.Main) { next.destroy() }
        }
    }

    @Test
    fun aDeniedSessionsProxyCoversTheSettingsProfile() = runBlocking {
        inSession(networkGranted = false) { openSettingsPage() }
        assertEquals(emptyList(), requests.map { it.path })
        openSettingsPage()
        assertTrue(requests.any { it.path == "/page" }, "the server was never reachable, so the case above shows nothing")
    }

    private fun busyFor(duration: Duration) =
        "(function () { var end = Date.now() + ${duration.inWholeMilliseconds}; while (Date.now() < end) {} })()"

    private companion object {
        const val PAGE = "<html><script>window.atFirst = '' + localStorage.getItem('left');</script></html>"

        const val STORAGE = """
            function database(mode, use) { return new Promise(function (ok, no) {
                var open = indexedDB.open('shared', 1);
                open.onupgradeneeded = function () { open.result.createObjectStore('s'); };
                open.onerror = function () { no(open.error); };
                open.onsuccess = function () {
                    var t = open.result.transaction('s', mode), q = use(t.objectStore('s'));
                    t.oncomplete = function () { open.result.close(); ok(q.result); };
                };
            }); }
            function webSql(use) { return new Promise(function (ok) {
                if (typeof openDatabase !== 'function') return ok('none');
                openDatabase('shared', '', 'shared', 100000).transaction(function (t) {
                    t.executeSql('CREATE TABLE IF NOT EXISTS s (v)');
                    use(t, ok);
                });
            }); }
            async function saved() {
                var fromCache = await caches.match('https://example.org/k');
                return 'database:' + (await database('readonly', function (s) { return s.get('k'); }) || 'none') +
                    ' cache:' + (fromCache ? await fromCache.text() : 'none') +
                    ' websql:' + await webSql(function (t, ok) {
                        t.executeSql('SELECT v FROM s', [], function (_, r) { ok(r.rows.length ? r.rows.item(0).v : 'none'); });
                    });
            }
            function get(url) { return new Promise(function (ok) {
                var x = new XMLHttpRequest(); x.open('GET', url); x.withCredentials = true;
                x.onloadend = function () { ok('' + x.status); }; x.send();
            }); }
        """
        const val SAVE = """
            await database('readwrite', function (s) { return s.put('mine', 'k'); });
            await (await caches.open('shared')).put('https://example.org/k', new Response('mine'));
            await webSql(function (t, ok) { t.executeSql('INSERT INTO s VALUES (?)', ['mine'], function () { ok(); }); });
        """
    }
}
