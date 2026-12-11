package com.anopticlabs.gravel.putbytes

import TestPebbleProtocolHandler
import io.rebble.libpebblecommon.connection.endpointmanager.putbytes.PutBytesSession
import io.rebble.libpebblecommon.di.ConnectionCoroutineScope
import io.rebble.libpebblecommon.packets.ObjectType
import io.rebble.libpebblecommon.packets.PutBytesAbort
import io.rebble.libpebblecommon.packets.PutBytesInit
import io.rebble.libpebblecommon.packets.PutBytesOutgoingPacket
import io.rebble.libpebblecommon.packets.PutBytesResponse
import io.rebble.libpebblecommon.packets.PutBytesResult
import io.rebble.libpebblecommon.protocolhelpers.PebblePacket
import io.rebble.libpebblecommon.services.PutBytesService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.RawSource
import kotlinx.io.buffered
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * A PutBytes transfer whose source fails to read after the watch opened it. The fake watch ACKs every command with cookie
 * 7, answering an abort [abortAnswerDelayMs] later, as PebbleOS answers one (main, put_bytes.c prv_do_abort); a session
 * opened after the first gets cookie 8.
 */
class ReadFailureAbortTest {
    private class FailingSource : RawSource {
        override fun readAtMostTo(sink: Buffer, byteCount: Long): Long = throw IOException("damaged")
        override fun close() {}
    }

    private val sent = mutableListOf<PebblePacket>()
    private val abortAnswerDelayMs = 100L

    private fun TestScope.session(): PutBytesSession {
        lateinit var service: PutBytesService
        fun ack(value: UInt) = PutBytesResponse().apply {
            result.set(PutBytesResult.ACK.value)
            cookie.set(value)
        }
        val watch = TestPebbleProtocolHandler { packet ->
            sent += packet
            when {
                packet is PutBytesAbort -> backgroundScope.launch {
                    delay(abortAnswerDelayMs)
                    service.receivedMessages.send(ack(7u))
                }
                packet is PutBytesInit && sent.any { it is PutBytesAbort } -> backgroundScope.launch {
                    delay(2 * abortAnswerDelayMs)
                    service.receivedMessages.send(ack(8u))
                }
                packet is PutBytesOutgoingPacket -> service.receivedMessages.send(ack(7u))
            }
        }
        service = PutBytesService(watch, ConnectionCoroutineScope(backgroundScope.coroutineContext))
        return PutBytesSession(service)
    }

    private fun aborts() = sent.filterIsInstance<PutBytesAbort>().map { it.cookie.get() }

    @Test
    fun anAppFileThatFailsToReadAbortsItsTransfer() = runTest {
        val session = session()
        assertFailsWith<IOException> {
            session.beginAppSession(1u, 120u, ObjectType.APP_EXECUTABLE, FailingSource().buffered()).collect()
        }
        assertEquals(listOf(7u), aborts())
        assertNull(session.currentSession.value)
        // A second session can start, so the first released the session lock.
        assertFailsWith<IOException> {
            session.beginAppSession(1u, 120u, ObjectType.APP_EXECUTABLE, FailingSource().buffered()).collect()
        }
    }

    @Test
    fun aSessionStartedRightAfterTheAbortGetsItsOwnAnswer() = runTest {
        val session = session()
        assertFailsWith<IOException> {
            session.beginAppSession(1u, 120u, ObjectType.APP_EXECUTABLE, FailingSource().buffered()).collect()
        }
        val opened = mutableListOf<UInt>()
        assertFailsWith<IOException> {
            session.beginSession(120u, ObjectType.FIRMWARE, 0u, "", FailingSource().buffered(), sendInstall = false)
                .collect { if (it is PutBytesSession.SessionState.Open) opened += it.cookie }
        }
        assertEquals(listOf(8u), opened)
    }

    @Test
    fun anAbortTheWatchDoesNotAnswerFreesTheSessionAfterTheWait() = runTest {
        lateinit var service: PutBytesService
        val watch = TestPebbleProtocolHandler { packet ->
            sent += packet
            if (packet is PutBytesOutgoingPacket && packet !is PutBytesAbort) {
                service.receivedMessages.send(PutBytesResponse().apply {
                    result.set(PutBytesResult.ACK.value)
                    cookie.set(7u)
                })
            }
        }
        service = PutBytesService(watch, ConnectionCoroutineScope(backgroundScope.coroutineContext))
        val session = PutBytesSession(service)
        val start = testScheduler.currentTime
        assertFailsWith<IOException> {
            session.beginAppSession(1u, 120u, ObjectType.APP_EXECUTABLE, FailingSource().buffered()).collect()
        }
        assertEquals(PutBytesSession.ABORT_ANSWER_TIMEOUT.inWholeMilliseconds, testScheduler.currentTime - start)
        assertNull(session.currentSession.value)
    }

    // Firmware and language packs keep upstream's behavior: the failure goes to the caller with no abort.
    @Test
    fun aFileSessionThatFailsToReadSendsNoAbort() = runTest {
        val session = session()
        fun firmware() =
            session.beginSession(120u, ObjectType.FIRMWARE, 0u, "", FailingSource().buffered(), sendInstall = false)
        assertFailsWith<IOException> { firmware().collect() }
        assertEquals(emptyList(), aborts())
        assertNull(session.currentSession.value)
        assertFailsWith<IOException> { firmware().collect() }
    }
}
