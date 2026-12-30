package com.anopticlabs.gravel.pkjs

import com.anopticlabs.gravel.pkjs.WatchappResetResult.Failed
import com.anopticlabs.gravel.pkjs.WatchappResetResult.NoAppFile
import com.anopticlabs.gravel.pkjs.WatchappResetResult.Reset
import io.rebble.libpebblecommon.database.Database
import io.rebble.libpebblecommon.di.LibPebbleCoroutineScope
import io.rebble.libpebblecommon.packets.blobdb.TimelineItem
import io.rebble.libpebblecommon.database.entity.buildTimelinePin
import io.rebble.libpebblecommon.database.entity.buildTimelineReminder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** A reset on the phone, with a real database. */
class WatchappResetTest {
    private val app = Uuid.parse("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")
    private val other = Uuid.parse("1b2c3d4e-5f6a-4b7c-9d8e-0f1a2b3c4d5e")
    private val captureApp = Uuid.parse("2c3d4e5f-6a7b-4c8d-ae9f-1a2b3c4d5e6f")

    private inner class Phone(scope: TestScope) {
        val database: Database = scope.testDatabase()
        val steps = mutableListOf<String>()
        val store = FakeWatchesToClearStore()
        val gate = WatchappSessionGate(store)
        var fileDeclares: String? = "0A1B2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d"
        var deletes = true
        var deleteTime = Duration.ZERO
        var renews = true
        val reset = WatchappReset(
            locker = database.lockerEntryDao(),
            pins = database.timelinePinDao(),
            reminders = database.timelineReminderDao(),
            ids = object : WatchappIds by FakeWatchappIds() {
                override fun renew(app: Uuid): Boolean {
                    steps += "new IDs for $app"
                    return renews
                }
            },
            savedData = { stores ->
                assertFalse(gate.tryEnter("late", app, "w1"), "a session could start while its data was deleted")
                steps += "deleted ${stores.sorted()}"
                delay(deleteTime)
                deletes
            },
            gate = gate,
            scope = LibPebbleCoroutineScope(scope.backgroundScope.coroutineContext),
            knownWatches = { setOf("w1", "w2") },
            declaredUuid = { fileDeclares ?: error("no file") },
            flags = { flag, entry -> flag == WatchappFlag.JavaScriptOnWatch && entry.id == other },
            captureApp = captureApp,
        )

        suspend fun pin(parent: Uuid): Uuid = buildTimelinePin(parent, Clock.System.now()) { layout = TimelineItem.Layout.GenericPin }
            .also { database.timelinePinDao().insertOrReplace(it) }.itemId

        suspend fun pins(parent: Uuid) = database.timelinePinDao().getPinsForWatchapp(parent).map { it.itemId }
    }

    private fun test(body: suspend TestScope.(Phone) -> Unit) = runTest {
        val phone = Phone(this)
        try {
            phone.database.lockerEntryDao().insertOrReplace(lockerEntry(app))
            body(phone)
        } finally {
            phone.database.close()
        }
    }

    @Test
    fun aResetDeletesTheSavedDataAndPinsAndThenGivesNewIds() = test { phone ->
        phone.pin(app)
        val othersPin = phone.pin(other)

        assertEquals(Reset, phone.reset.resetWatchapp(app))

        val stores = listOf("$app", "$app".uppercase(), "0A1B2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d", "$app-config").sorted()
        assertEquals(listOf("deleted $stores", "new IDs for $app"), phone.steps)
        assertEquals(emptyList(), phone.pins(app))
        assertEquals(listOf(othersPin), phone.pins(other))
        assertEquals(mapOf(app to setOf("w1", "w2")), phone.store.saved)
    }

    @Test
    fun aFileThatNamesAnotherAppLeavesThatAppsData() = test { phone ->
        for (declared in listOf("$other", "not a uuid")) {
            phone.steps.clear()
            phone.fileDeclares = declared

            assertEquals(Reset, phone.reset.resetWatchapp(app))

            assertEquals("deleted ${listOf("$app", "$app".uppercase(), "$app-config").sorted()}", phone.steps.first())
        }
    }

    @Test
    fun theAppsSessionEndsBeforeItsDataIsDeleted() = test { phone ->
        phone.gate.tryEnter("session", app, "w1")

        val result = async { phone.reset.resetWatchapp(app) }
        runCurrent()
        assertEquals(emptyList(), phone.steps)
        phone.gate.leave("session")

        assertEquals(Reset, result.await())
    }

    @Test
    fun theRemindersOfTheAppsPinsGoToo() = test { phone ->
        val reminders = phone.database.timelineReminderDao()
        val pin = phone.pin(app)
        reminders.insertOrReplace(buildTimelineReminder(pin, Clock.System.now()) {})

        assertEquals(Reset, phone.reset.resetWatchapp(app))

        assertEquals(emptyList(), reminders.getRemindersForPin(pin))
    }

    @Test
    fun aResetIsFinishedThoughItsCallerGoesAway() = test { phone ->
        phone.deleteTime = 1.seconds
        val caller = launch { phone.reset.resetWatchapp(app) }
        advanceTimeBy(500.milliseconds)
        assertEquals(1, phone.steps.size)

        caller.cancel()
        advanceTimeBy(5.seconds)

        assertEquals("new IDs for $app", phone.steps.last())
    }

    @Test
    fun aSecondResetWaitsForTheFirst() = test { phone ->
        phone.deleteTime = 1.seconds

        val results = listOf(async { phone.reset.resetWatchapp(app) }, async { phone.reset.resetWatchapp(app) }).awaitAll()

        assertEquals(listOf(Reset, Reset), results)
        assertEquals(listOf("deleted", "new", "deleted", "new"), phone.steps.map { it.substringBefore(' ') })
    }

    @Test
    fun withoutTheAppsFileNothingIsReset() = test { phone ->
        phone.fileDeclares = null
        val pin = phone.pin(app)

        assertEquals(NoAppFile, phone.reset.resetWatchapp(app))

        assertEquals(emptyList(), phone.steps)
        assertEquals(listOf(pin), phone.pins(app))
        assertEquals(emptyMap(), phone.store.saved)
    }

    @Test
    fun aStepThatFailsKeepsTheOldIds() = test { phone ->
        phone.deletes = false
        assertEquals(Failed, phone.reset.resetWatchapp(app))
        assertEquals(emptyMap(), phone.store.saved)

        phone.deletes = true
        phone.store.fails = true
        assertEquals(Failed, phone.reset.resetWatchapp(app))

        assertTrue(phone.steps.none { it.startsWith("new IDs") }, "${phone.steps}")

        phone.store.fails = false
        phone.renews = false
        assertEquals(Failed, phone.reset.resetWatchapp(app))
    }

    @Test
    fun aSessionThatDoesNotStopLeavesTheAppAsItWas() = test { phone ->
        phone.gate.tryEnter("session", app, "w1")

        assertEquals(Failed, phone.reset.resetWatchapp(app))

        assertEquals(emptyList(), phone.steps)
        assertEquals(emptyMap(), phone.store.saved)
    }

    @Test
    fun anAppWithJavaScriptOnTheWatchLeavesDataThere() = test { phone ->
        phone.database.lockerEntryDao().insertOrReplace(lockerEntry(other))

        assertFalse(phone.reset.leavesDataOnWatch(app))
        assertTrue(phone.reset.leavesDataOnWatch(other))
        assertFalse(phone.reset.leavesDataOnWatch(Uuid.random()))
    }

    @Test
    fun theLastResetOfEachAppIsKnownWhileItRunsAndAfter() = test { phone ->
        phone.deleteTime = 1.seconds
        assertEquals(emptyMap(), phone.reset.lastResets.value)

        val caller = launch { phone.reset.resetWatchapp(app) }
        advanceTimeBy(500.milliseconds)
        assertEquals(mapOf(app to null), phone.reset.lastResets.value)
        caller.cancel()
        advanceTimeBy(5.seconds)
        assertEquals(mapOf(app to Reset), phone.reset.lastResets.value)

        phone.fileDeclares = null
        phone.reset.resetWatchapp(app)
        assertEquals(mapOf(app to NoAppFile), phone.reset.lastResets.value)
    }

    @Test
    fun aResetThatWaitsForAnotherAppsIsUnderWay() = test { phone ->
        phone.database.lockerEntryDao().insertOrReplace(lockerEntry(other))
        phone.deleteTime = 1.seconds

        launch { phone.reset.resetWatchapp(app) }
        launch { phone.reset.resetWatchapp(other) }
        advanceTimeBy(500.milliseconds)

        assertEquals(mapOf(app to null, other to null), phone.reset.lastResets.value)
        advanceTimeBy(5.seconds)
        assertEquals(mapOf(app to Reset, other to Reset), phone.reset.lastResets.value)
    }

    @Test
    fun theAppWhoseDataTheEmbeddingAppKeepsHasNoReset() = test { phone ->
        assertFalse(phone.reset.canReset(captureApp))
        assertTrue(phone.reset.canReset(app))
    }

    @Test
    fun builtInAndUnknownAppsAreRefused() = test { phone ->
        phone.database.lockerEntryDao().insertOrReplace(lockerEntry(other, systemApp = true))

        assertEquals(NoAppFile, phone.reset.resetWatchapp(other))
        assertEquals(NoAppFile, phone.reset.resetWatchapp(Uuid.random()))

        assertEquals(emptyList(), phone.steps)
    }
}
