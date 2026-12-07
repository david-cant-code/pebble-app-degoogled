package com.anopticlabs.gravel.rebble

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.russhwolf.settings.Settings
import coredevices.database.AppstoreSourceDao
import coredevices.pebble.services.AppStoreHomeResult
import coredevices.pebble.services.PebbleWebServices
import coredevices.pebble.ui.AppstoreSettingsScreen
import coredevices.pebble.ui.AppstoreSettingsScreenViewModel
import coredevices.pebble.ui.NoOpNavBarNav
import coredevices.pebble.ui.WrapperTopBarParams
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.locker.AppType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.loadKoinModules
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module
import org.koin.mp.KoinPlatform
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertTrue

/**
 * Configure Appstore Sources on the running app's graph: a tick on the built-in Rebble App Store's box asks first, Cancel
 * leaves it off with no acknowledgement, and Turn on after a tap on its row records the acknowledgement and turns it on.
 * For the test, the screen's store reload counts its calls and contacts no store. Puts back the reload, the store's row
 * and the acknowledgement afterwards. A run whose process dies between the setup removing the acknowledgement and Turn
 * on recording it leaves none, so the next app start turns the store off and deletes its hearts and Hearted collections;
 * a death at another point can leave an acknowledgement on record with the store on or off.
 */
class RebbleStoreTurnOnScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val koin = KoinPlatform.getKoin()
    private val sources = koin.get<AppstoreSourceDao>()
    private val settings = koin.get<Settings>()
    private val acknowledgement = koin.get<RebbleStoreAcknowledgement>()
    private val builtIn = runBlocking { sources.getAllSources().first().single { it.isBuiltInRebbleStore() } }
    private val acknowledged = acknowledgement.isRecorded
    private val reloads = AtomicInteger()

    private fun storeIsOn() = runBlocking { sources.getAllSources().first().single { it.id == builtIn.id }.enabled }

    // A tap's work waits on Room's threads, and coroutines the composition launches run on the rule's test clock
    // (ui-test-junit4 1.11.2, v2 createComposeRule), so a check that nothing happened holds over 2 s of real time with
    // the test clock advanced alongside.
    private fun assertStaysTrue(message: String, condition: () -> Boolean) {
        repeat(20) {
            Thread.sleep(100)
            compose.mainClock.advanceTimeBy(100)
            compose.waitForIdle()
            assertTrue(condition(), message)
        }
    }

    @Before
    fun startWithTheStoreOffAndNoAcknowledgement() = runBlocking {
        sources.setSourceEnabled(builtIn.id, false)
        settings.remove(ACKNOWLEDGEMENT_KEY)
        val web = CountingReloads(koin.get(), reloads)
        loadKoinModules(module { viewModel { AppstoreSettingsScreenViewModel(get(), get(), web) } })
    }

    @After
    fun putItBack() = runBlocking {
        loadKoinModules(module { viewModelOf(::AppstoreSettingsScreenViewModel) })
        sources.setSourceEnabled(builtIn.id, builtIn.enabled)
        if (acknowledged) acknowledgement.record() else settings.remove(ACKNOWLEDGEMENT_KEY)
    }

    @Test
    fun aTickAsksFirstAndOnlyTurnOnTurnsTheStoreOn() {
        compose.setContent { AppstoreSettingsScreen(NoOpNavBarNav, WrapperTopBarParams) }
        // A row shows a spinner until the collections have loaded and the rows above it have their final height.
        compose.waitUntil(5_000) {
            compose.onAllNodes(isToggleable()).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).fetchSemanticsNodes().isEmpty()
        }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(builtIn.title))

        compose.onNode(isToggleable() and hasAnyAncestor(hasText(builtIn.title))).performClick()
        compose.onNodeWithText(REBBLE_STORE_TURN_ON_TITLE).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(REBBLE_STORE_TURN_ON_TITLE).assertDoesNotExist()
        assertStaysTrue("Cancel turned the store on, recorded the acknowledgement or reloaded") {
            !storeIsOn() && !acknowledgement.isRecorded && reloads.get() == 0
        }

        compose.onNodeWithText(builtIn.title).performClick()
        compose.onNodeWithText("Turn on").performClick()
        compose.waitUntil(5_000) { storeIsOn() && reloads.get() == 2 }
        assertTrue(acknowledgement.isRecorded)
        assertStaysTrue("Turn on reloaded more than once") { reloads.get() == 2 }
    }

    private class CountingReloads(real: PebbleWebServices, private val reloads: AtomicInteger) : PebbleWebServices by real {
        override suspend fun fetchAppStoreHome(
            type: AppType,
            hardwarePlatform: WatchType?,
            enabledOnly: Boolean,
            useCache: Boolean,
        ): List<AppStoreHomeResult> {
            reloads.incrementAndGet()
            return emptyList()
        }
    }

    private companion object {
        const val ACKNOWLEDGEMENT_KEY = "rebble_store_google_acknowledged"
    }
}
