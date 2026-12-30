package com.anopticlabs.gravel.pkjs

import android.webkit.WebView
import androidx.test.filters.SmallTest
import androidx.test.platform.app.InstrumentationRegistry
import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.io.rebble.libpebblecommon.js.WebViewJSLocalStorageInterface
import io.rebble.libpebblecommon.js.createJSSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/** Watchapps' saved data on the phone's disk, in this test package's own storage. */
@SmallTest
class InstalledWatchappDataTest {
    private val context = InstrumentationRegistry.getInstrumentation().context
    private val app = "${Uuid.random()}"
    private val other = "${Uuid.random()}"

    private fun store(name: String) = createJSSettings(AppContext(context), name)

    private fun onDisk(name: String) = File(context.dataDir, "shared_prefs/${context.packageName}_pkjs_$name.xml")

    @After
    fun cleanUp() = listOf(app, "$app-config", other).forEach { context.deleteSharedPreferences("${context.packageName}_pkjs_$it") }

    @Test
    fun theNamedStoresAreEmptyOnTheDiskAndOthersStay() = runBlocking {
        for (name in listOf(app, "$app-config", other)) store(name).putString("city", "Seattle")

        assertTrue(InstalledWatchappData(context).delete(setOf(app, "$app-config")))

        // Read without a wait: the saves above write to the disk later.
        for (name in listOf(app, "$app-config")) {
            assertFalse("Seattle" in onDisk(name).readText(), name)
            assertEquals(emptySet(), store(name).keys)
        }
        assertEquals("Seattle", store(other).getStringOrNull("city"))
        Thread.sleep(500)
        assertFalse("Seattle" in onDisk(app).readText(), "an earlier save came back")
    }

    @Test
    fun aSettingsPageThatStillSavesAsItClosesIsWaitedFor() = runBlocking {
        val name = "$app-config"
        withContext(Dispatchers.Main) {
            val page = WebView(context)
            page.settings.javaScriptEnabled = true
            page.addJavascriptInterface(WebViewJSLocalStorageInterface(name, AppContext(context)) {}, "_localStorage")
            WatchappBrowserData.settingsScreenOpened()
            val slowSave = "var end = Date.now() + 1000; while (Date.now() < end) {} _localStorage.setItem('city', 'Seattle');"
            page.evaluateJavascript(slowSave, null)
            WatchappBrowserData.settingsScreenClosed(listOf(page))
        }
        // The close is dispatched; without this the reset could be first in line.
        withContext(Dispatchers.Main) { yield() }

        assertTrue(InstalledWatchappData(context).delete(setOf(name)))

        Thread.sleep(1500)
        assertEquals(emptySet(), store(name).keys)
    }
}
