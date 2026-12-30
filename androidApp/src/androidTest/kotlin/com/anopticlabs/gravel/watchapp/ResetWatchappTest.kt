package com.anopticlabs.gravel.watchapp

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.anopticlabs.gravel.app.NOTEBOOK_WATCH_APP_UUID
import com.anopticlabs.gravel.install.testPbw
import com.anopticlabs.gravel.pkjs.ResetWatchappButton
import com.anopticlabs.gravel.pkjs.WatchappResetResult
import com.anopticlabs.gravel.pkjs.WatchesToClearFile
import io.rebble.libpebblecommon.connection.FakeLibPebble
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.Location
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.Network
import io.rebble.libpebblecommon.locker.PermissionSetting.Allow
import io.rebble.libpebblecommon.locker.PermissionSetting.Deny
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.koin.mp.KoinPlatform
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/**
 * A reset through the running app's own LibPebble, for an app it stores and removes, and the button that starts one.
 *
 * Run with:
 * adb shell am instrument -w -r -e class \
 *   com.anopticlabs.gravel.watchapp.ResetWatchappTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
class ResetWatchappTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val libPebble = KoinPlatform.getKoin().get<LibPebble>()
    private val app = Uuid.random()
    private val stores = listOf("$app", "$app-config")

    private fun preferences(store: String) = context.getSharedPreferences("${context.packageName}_pkjs_$store", Context.MODE_PRIVATE)

    @After
    fun cleanUp() = runBlocking<Unit> {
        libPebble.removeApp(app)
        stores.forEach { context.deleteSharedPreferences("${context.packageName}_pkjs_$it") }
        File(context.filesDir, "watchapp_id_secret-$app").delete()
        // The reset noted the app for each watch this phone knows.
        WatchesToClearFile(context).run { save(load() - app) }
    }

    @Test
    fun aResetEmptiesTheAppsStoresChangesItsIdsAndKeepsItsAccess() = runBlocking {
        assertTrue(libPebble.sideloadAppWithoutLaunch(testPbw(context, "$app"), app), "the app was not stored")
        libPebble.setWatchappPermission(app, Network, Allow)
        libPebble.setWatchappPermission(app, Location, Deny)
        stores.forEach { preferences(it).edit().putString("city", "Seattle").commit() }
        val before = libPebble.getAccountToken(app)

        assertEquals(WatchappResetResult.Reset, libPebble.resetWatchapp(app))

        stores.forEach { assertEquals(emptyMap<String, Any?>(), preferences(it).all, it) }
        assertNotEquals(before, libPebble.getAccountToken(app))
        assertEquals(Allow, libPebble.watchappPermissionSetting(app, Network).first())
        assertEquals(Deny, libPebble.watchappPermissionSetting(app, Location).first())
        assertTrue(app in libPebble.getAllLockerUuids().first())
        assertEquals(WatchappResetResult.Reset, libPebble.lastResets.value[app])
    }

    /** An app's reset that ends when [outcome] is given. */
    private class Resets(private val fake: FakeLibPebble = FakeLibPebble()) : LibPebble by fake {
        val outcome = CompletableDeferred<WatchappResetResult>()

        override suspend fun leavesDataOnWatch(app: Uuid) = true

        override suspend fun resetWatchapp(app: Uuid): WatchappResetResult {
            fake.lastResets.value = mapOf(app to null)
            return outcome.await().also { fake.lastResets.value = mapOf(app to it) }
        }
    }

    @Test
    fun theButtonAsksFirstAndSaysWhatHappened() {
        val resets = Resets()
        // Called from a background thread.
        val said = CopyOnWriteArrayList<String>()
        var pageOpen by mutableStateOf(true)
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (pageOpen) ResetWatchappButton(app, "Clock", say = { said += it }, libPebble = resets)
            }
        }
        val button = compose.onNodeWithText("Reset app ID and data")
        val question = compose.onNodeWithText("Reset Clock?")
        fun ask() {
            button.performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Reset Clock?").fetchSemanticsNodes().isNotEmpty() }
        }

        ask()
        compose.onNodeWithText("Permanent watch ID is on", substring = true).assertDoesNotExist()
        compose.onNodeWithText("This app may keep some of its data on your watch", substring = true).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        question.assertDoesNotExist()
        assertEquals(emptyMap(), resets.lastResets.value)

        ask()
        compose.onNodeWithText("Reset").performClick()
        compose.waitUntil(5_000) { resets.lastResets.value == mapOf(app to null) }
        button.assertIsNotEnabled()
        // The page closes and is opened again while the reset runs.
        pageOpen = false
        compose.waitForIdle()
        button.assertDoesNotExist()
        pageOpen = true
        compose.waitForIdle()
        button.assertIsNotEnabled()

        resets.outcome.complete(WatchappResetResult.NoAppFile)
        compose.waitUntil(5_000) { said.size == 2 }
        val failure = "Couldn't get or read the file for Clock, so nothing was reset"
        assertEquals(listOf("Resetting Clock", failure), said.toList())
        button.assertIsEnabled()
        compose.onNodeWithText(failure).assertExists()
    }

    @Test
    fun aResetThatWorkedLeavesNoTextOnThePage() {
        val done = FakeLibPebble().apply { lastResets.value = mapOf(app to WatchappResetResult.Reset, Uuid.random() to WatchappResetResult.Failed) }
        compose.setContent { Column { ResetWatchappButton(app, "Clock", say = {}, libPebble = done) } }

        compose.onNodeWithText("Reset app ID and data").assertIsEnabled()
        compose.onNodeWithText("Clock", substring = true).assertDoesNotExist()
    }

    @Test
    fun gravelsOwnWatchAppHasNoButton() {
        var shown by mutableStateOf(NOTEBOOK_WATCH_APP_UUID)
        compose.setContent { Column { ResetWatchappButton(shown, "Clock", say = {}) } }
        val button = compose.onNodeWithText("Reset app ID and data")

        button.assertDoesNotExist()
        shown = app
        button.assertExists()
    }
}
