package com.anopticlabs.gravel.install

import com.anopticlabs.gravel.concurrent.Deadlined
import com.anopticlabs.gravel.concurrent.awaitWithin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.io.Buffer
import kotlinx.io.RawSource
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid

/** awaitWithin and IncomingFileStore with real threads: work blocked past its deadline, then let go. */
class IncomingFilesDeadlineTest {
    private val directory = Path(SystemTemporaryDirectory, "incoming-deadline-test-${Uuid.random()}")
    private val scope = CoroutineScope(Dispatchers.Default)

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        if (SystemFileSystem.exists(directory)) {
            SystemFileSystem.list(directory).forEach { SystemFileSystem.delete(it) }
            SystemFileSystem.delete(directory)
        }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out waiting for $what" }
            Thread.sleep(20)
        }
    }

    private class BlockedSource(private val dataAfterGate: Boolean) : RawSource {
        val gate = CountDownLatch(1)
        val started = CountDownLatch(1)
        @Volatile var closed = false
        private var reads = 0
        override fun readAtMostTo(sink: Buffer, byteCount: Long): Long {
            if (reads++ == 0) {
                started.countDown()
                gate.await()
                if (dataAfterGate) {
                    sink.write(ByteArray(10))
                    return 10
                }
            }
            return -1
        }
        override fun close() {
            closed = true
        }
    }

    private fun noFiles() = !SystemFileSystem.exists(directory) || SystemFileSystem.list(directory).isEmpty()

    private fun copyBlockedPastItsDeadline(dataAfterGate: Boolean) = runBlocking {
        val source = BlockedSource(dataAfterGate)
        val store = IncomingFileStore(directory)
        val late = mutableListOf<IncomingCopy>()
        try {
            val result = awaitWithin(scope, 2_000.milliseconds, onLate = { late += it }) { store.copy(source, "pbw") }
            assertEquals(Deadlined.TimedOut, result)
            assertTrue(source.started.count == 0L, "the copy never reached its source")
            waitFor("the abandoned copy to close its source while its read is blocked") { source.closed }
            waitFor("the abandoned copy's file to go while its read is blocked") { noFiles() }
        } finally {
            source.gate.countDown()
        }
        Thread.sleep(200)
        assertTrue(noFiles(), "the abandoned copy left a file once its read returned")
        assertEquals(emptyList(), late)
    }

    @Test
    fun aCopyLetGoAfterItsDeadlineWithMoreToReadLeavesNoFile() = copyBlockedPastItsDeadline(dataAfterGate = true)

    @Test
    fun aCopyThatFinishesAfterItsDeadlineLeavesNoFile() = copyBlockedPastItsDeadline(dataAfterGate = false)

    @Test
    fun aResultReturnedAfterTheDeadlineGoesToOnLate() = runBlocking {
        val gate = CountDownLatch(1)
        val started = CountDownLatch(1)
        val late = mutableListOf<String>()
        val result = awaitWithin(scope, 2_000.milliseconds, onLate = { synchronized(late) { late += it } }) {
            started.countDown()
            gate.await()
            "late"
        }
        assertTrue(started.count == 0L, "the block never started")
        assertEquals(Deadlined.TimedOut, result)
        gate.countDown()
        waitFor("onLate") { synchronized(late) { late.isNotEmpty() } }
        assertEquals(listOf("late"), late)
    }

    @Test
    fun aResultInTimeIsReturnedAndAFailureIsRethrown() = runBlocking {
        assertEquals(Deadlined.Done("x"), awaitWithin(scope, 1_000.milliseconds, onLate = {}) { "x" })
        assertEquals(Deadlined.Done(null), awaitWithin<String>(scope, 1_000.milliseconds, onLate = {}) { null })
        val failure = runCatching { awaitWithin<String>(scope, 1_000.milliseconds, onLate = {}) { error("boom") } }
        assertTrue(failure.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun aDrippingCopyStopsAfterItsDeadline() = runBlocking {
        val started = CountDownLatch(1)
        val dripping = object : RawSource {
            @Volatile var closed = false
            override fun readAtMostTo(sink: Buffer, byteCount: Long): Long {
                started.countDown()
                Thread.sleep(5)
                sink.writeByte(1)
                return 1
            }
            override fun close() {
                closed = true
            }
        }
        val store = IncomingFileStore(directory)
        assertEquals(Deadlined.TimedOut, awaitWithin(scope, 2_000.milliseconds, onLate = {}) { store.copy(dripping, "pbw") })
        assertTrue(started.count == 0L, "the copy never reached its source")
        waitFor("the dripping copy to stop") { dripping.closed }
    }

    @Test
    fun aCopyQueuedBehindBusyThreadsIsClosedAtItsDeadlineAndNeverRuns() = runBlocking {
        val busy = Dispatchers.IO.limitedParallelism(1)
        val hold = CountDownLatch(1)
        val holding = CountDownLatch(1)
        scope.launch(busy) {
            holding.countDown()
            hold.await()
        }
        val source = BlockedSource(dataAfterGate = false)
        source.gate.countDown()
        try {
            assertTrue(holding.await(5, TimeUnit.SECONDS), "the thread was never held")
            val store = IncomingFileStore(directory, ioDispatcher = busy)
            val result = awaitWithin(scope, 1_000.milliseconds, onLate = {}) { store.copy(source, "pbw") }
            assertEquals(Deadlined.TimedOut, result)
            waitFor("the queued copy's source to close while the thread is held") { source.closed }
        } finally {
            hold.countDown()
        }
        Thread.sleep(200)
        assertEquals(1L, source.started.count, "the queued copy ran after its deadline")
        assertTrue(noFiles())
    }

    @Test
    fun anOpenQueuedBehindBusyThreadsNeverRunsOnceItsCallerGaveUp() = runBlocking {
        val busy = Dispatchers.IO.limitedParallelism(1)
        val hold = CountDownLatch(1)
        val holding = CountDownLatch(1)
        scope.launch(busy) {
            holding.countDown()
            hold.await()
        }
        val opened = AtomicInteger()
        try {
            assertTrue(holding.await(5, TimeUnit.SECONDS), "the thread was never held")
            val caller = scope.async { openUnlessCanceled(busy) { opened.incrementAndGet(); AutoCloseable {} } }
            delay(200)
            // Joined, so the caller's own handling of its cancellation has run before the thread is let go.
            caller.cancelAndJoin()
        } finally {
            hold.countDown()
        }
        Thread.sleep(200)
        assertEquals(0, opened.get())
    }

    @Test
    fun theIntakeRunsAtMostFourReadsAtOnce() = runBlocking {
        val gate = CountDownLatch(1)
        val running = AtomicInteger()
        val most = AtomicInteger()
        val fourStarted = CountDownLatch(4)
        val jobs = List(5) {
            scope.launch(INTAKE_DISPATCHER) {
                most.accumulateAndGet(running.incrementAndGet()) { a, b -> maxOf(a, b) }
                fourStarted.countDown()
                gate.await()
                running.decrementAndGet()
            }
        }
        try {
            assertTrue(fourStarted.await(5, TimeUnit.SECONDS), "four reads never ran at once")
            Thread.sleep(200)
            assertEquals(4, running.get())
        } finally {
            gate.countDown()
        }
        jobs.joinAll()
        assertEquals(4, most.get())
    }

    @Test
    fun aStreamOpenedForACanceledCallerIsClosed() = runBlocking {
        val gate = CountDownLatch(1)
        val started = CountDownLatch(1)
        val stream = object : AutoCloseable {
            @Volatile var closed = false
            override fun close() {
                closed = true
            }
        }
        try {
            val result = awaitWithin(scope, 2_000.milliseconds, onLate = {}) {
                started.countDown()
                openUnlessCanceled(Dispatchers.IO) {
                    gate.await()
                    stream
                }
            }
            assertEquals(Deadlined.TimedOut, result)
            assertTrue(started.count == 0L, "the block never started")
            gate.countDown()
            waitFor("the late stream to close") { stream.closed }
        } finally {
            gate.countDown()
        }
    }
}
