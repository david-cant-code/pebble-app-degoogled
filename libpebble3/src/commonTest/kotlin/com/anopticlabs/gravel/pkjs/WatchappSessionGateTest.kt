package com.anopticlabs.gravel.pkjs

import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class FakeWatchesToClearStore(var saved: Map<Uuid, Set<String>> = emptyMap()) : WatchesToClearStore {
    var fails = false
    var saves = 0
    var saveTime = Duration.ZERO
    var whenSaved: () -> Unit = {}

    override fun load() = saved

    override suspend fun save(watches: Map<Uuid, Set<String>>) {
        saves++
        if (fails) throw IOException("no space")
        if (saveTime > Duration.ZERO) delay(saveTime)
        saved = watches
        whenSaved()
        // As a store that saves on another thread does.
        currentCoroutineContext().ensureActive()
    }
}

class WatchappSessionGateTest {
    private val app = Uuid.parse("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")
    private val other = Uuid.parse("1b2c3d4e-5f6a-4b7c-9d8e-0f1a2b3c4d5e")
    private val store = FakeWatchesToClearStore()
    private val gate = WatchappSessionGate(store)

    @Test
    fun aResetWaitsForTheAppsSessionsAndKeepsNewOnesOut() = runTest {
        val running = MutableStateFlow<Uuid?>(app)
        val seen = mutableListOf<Uuid?>()
        backgroundScope.launch { gate.allowed(running, "w1").collect { if (seen.isEmpty() || seen.last() != it) seen += it } }
        runCurrent()
        assertTrue(gate.tryEnter("s1", app, "w1"))
        assertTrue(gate.tryEnter("s2", other, "w2"))

        val reset = async {
            gate.withoutSessions(app) {
                assertNull(gate.allowedNow(app, "w1"))
                assertFalse(gate.tryEnter("s3", app, "w2"))
                assertEquals(other, gate.allowedNow(other, "w1"))
                "done"
            }
        }
        runCurrent()
        assertFalse(reset.isCompleted, "ran beside a session")
        gate.leave("s1")

        assertEquals("done", reset.await())
        runCurrent()
        assertEquals(listOf(app, null, app), seen)
        assertTrue(gate.tryEnter("s3", app, "w2"))
    }

    @Test
    fun aSessionThatDoesNotStopEndsTheResetAndKeepsTheAppUsable() = runTest {
        gate.tryEnter("s1", app, "w1")

        assertNull(gate.withoutSessions(app) { error("ran beside a session") })

        assertEquals(app, gate.allowedNow(app, "w1"))
    }

    // As long as WebViewJsRunner.persistLocalStorage may take.
    @Test
    fun aResetWaitsForASessionThatTakesThreeSecondsToStop() = runTest {
        gate.tryEnter("s1", app, "w1")
        backgroundScope.launch {
            delay(3.seconds)
            gate.leave("s1")
        }

        assertEquals("done", gate.withoutSessions(app) { "done" })
    }

    @Test
    fun aWatchThatIsStillToBeClearedGetsNoSessionOfTheApp() = runTest {
        gate.requireClear(app, setOf("w1", "w2"))

        assertFalse(gate.tryEnter("s1", app, "w1"))
        assertTrue(gate.tryEnter("s2", other, "w1"))
        assertTrue(gate.tryEnter("s3", app, "w3"))
        assertEquals(setOf(app), gate.appsToClear("w1").first())

        gate.cleared(app, "w1")

        assertTrue(gate.tryEnter("s1", app, "w1"))
        assertEquals(emptySet(), gate.appsToClear("w1").first())
        assertEquals(setOf(app), gate.appsToClear("w2").first())
    }

    @Test
    fun theWatchesToClearOutliveTheProcess() = runTest {
        gate.requireClear(app, setOf("w1", "w2"))
        gate.requireClear(app, setOf("w3"))
        gate.cleared(app, "w1")

        val later = WatchappSessionGate(store)
        assertFalse(later.tryEnter("s", app, "w2"))
        assertFalse(later.tryEnter("s", app, "w3"))
        assertTrue(later.tryEnter("s", app, "w1"))
        later.cleared(app, "w2")
        later.cleared(app, "w3")

        assertEquals(emptyMap(), store.saved)
    }

    @Test
    fun aClearThatCannotBeStoredStillLetsTheAppRun() = runTest {
        gate.requireClear(app, setOf("w1"))
        store.fails = true

        gate.cleared(app, "w1")

        assertTrue(gate.tryEnter("s", app, "w1"))
        assertFailsWith<IOException> { gate.requireClear(app, setOf("w1")) }
        assertEquals(app, gate.allowedNow(app, "w1"))
    }

    @Test
    fun aClearThatCannotBeStoredIsStoredLater() = runTest {
        gate.requireClear(app, setOf("w1", "w2"))
        backgroundScope.launch { gate.storeUnstored() }
        store.fails = true
        gate.cleared(app, "w1")
        delay(5.minutes)
        assertEquals(mapOf(app to setOf("w1", "w2")), store.saved)

        store.fails = false
        delay(1.minutes)
        val saves = store.saves
        delay(5.minutes)

        assertEquals(mapOf(app to setOf("w2")), store.saved)
        assertEquals(saves, store.saves)
    }

    @Test
    fun aWatchWithTwoNamesIsNotedUnderTheOneItConnectsWith() = runTest {
        gate.requireClear(app, setOf("old", "w2"))

        gate.sameWatch("new", setOf("old"))

        assertNull(gate.allowedNow(app, "new"))
        assertEquals(mapOf(app to setOf("new", "w2")), store.saved)
        gate.requireClear(other, setOf("old", "new"))
        assertEquals(setOf("new"), store.saved[other])

        gate.sameWatch("old", setOf("new"))
        gate.requireClear(other, setOf("old", "new"))
        assertEquals(setOf("old"), store.saved[other])
    }

    @Test
    fun aClosedWatchfaceIsRememberedForItsWatchAlone() {
        gate.noteClosedFace(app, "w1")
        gate.noteClosedFace(app, "w2")

        gate.forgetClosedFace(app, "w2")

        assertEquals(setOf(app), gate.closedFaces("w1"))
        assertEquals(emptySet(), gate.closedFaces("w2"))
    }

    @Test
    fun aClosedWatchfaceIsRememberedUnderTheWatchsNewName() = runTest {
        gate.noteClosedFace(app, "old")
        gate.noteClosedFace(other, "another watch")

        gate.sameWatch("new", setOf("old"))

        assertEquals(setOf(app), gate.closedFaces("new"))
        assertEquals(setOf(other), gate.closedFaces("another watch"))
    }

    @Test
    fun changesNotedAtTheSameTimeAreAllKept() = runTest {
        gate.requireClear(app, setOf("w1", "w2"))
        store.saveTime = 1.seconds

        launch { gate.cleared(app, "w1") }
        launch { gate.requireClear(other, setOf("w1")) }
        launch { gate.cleared(app, "w2") }
        advanceUntilIdle()

        assertEquals(mapOf(other to setOf("w1")), store.saved)
        assertEquals(app, gate.allowedNow(app, "w1"))
        assertEquals(app, gate.allowedNow(app, "w2"))
        assertNull(gate.allowedNow(other, "w1"))
    }

    @Test
    fun aStartWaitsUntilTheWatchIsCleared() = runTest {
        gate.requireClear(app, setOf("w1"))
        val start = launch { gate.awaitAllowed(app, "w1") }
        runCurrent()
        gate.awaitAllowed(other, "w1")
        gate.awaitAllowed(app, "w2")
        assertFalse(start.isCompleted)

        gate.cleared(app, "w1")

        runCurrent()
        assertTrue(start.isCompleted)
    }
}
