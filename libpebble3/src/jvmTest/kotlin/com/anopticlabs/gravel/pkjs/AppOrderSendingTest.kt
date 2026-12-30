package com.anopticlabs.gravel.pkjs

import com.russhwolf.settings.MapSettings
import io.rebble.libpebblecommon.LibPebbleConfig
import io.rebble.libpebblecommon.PacketPriority
import io.rebble.libpebblecommon.WatchConfigFlow
import io.rebble.libpebblecommon.connection.PebbleProtocolHandler
import io.rebble.libpebblecommon.connection.PebbleSocketIdentifier
import io.rebble.libpebblecommon.connection.endpointmanager.AppOrderManager
import io.rebble.libpebblecommon.connection.endpointmanager.blobdb.RealTimeProvider
import io.rebble.libpebblecommon.database.dao.LockerEntryRealDao
import io.rebble.libpebblecommon.di.ConnectionCoroutineScope
import io.rebble.libpebblecommon.packets.AppReorderRequest
import io.rebble.libpebblecommon.protocolhelpers.PebblePacket
import io.rebble.libpebblecommon.services.AppReorderService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class AppOrderSendingTest {
    private val face = Uuid.parse("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")
    private val otherFace = Uuid.parse("1b2c3d4e-5f6a-4b7c-9d8e-0f1a2b3c4d5e")
    private val app = Uuid.parse("2c3d4e5f-6a7b-4c8d-8e9f-1a2b3c4d5e6f")

    private val otherApp = Uuid.parse("3d4e5f6a-7b8c-4d9e-9fa0-2b3c4d5e6f7a")
    private var beforeTheAppsAreRead: suspend () -> Unit = {}
    private val sent = mutableListOf<List<Uuid>>()
    private val settings = MapSettings()
    private val watch = object : PebbleProtocolHandler {
        private var sending = false
        override val inboundMessages = MutableSharedFlow<PebblePacket>()
        override val rawInboundMessages = emptyFlow<ByteArray>()
        override suspend fun send(message: ByteArray, priority: PacketPriority) = error("not used")
        override suspend fun send(message: PebblePacket, priority: PacketPriority) {
            check(!sending) { "two orders at once" }
            sending = true
            delay(1.seconds)
            sent += (message as AppReorderRequest).appList.list.map { it.get() }
            sending = false
        }
    }

    private fun test(body: suspend TestScope.(LockerEntryRealDao, AppOrderManager) -> Unit) = runTest {
        val database = testDatabase()
        val real = database.lockerEntryDao()
        real.insertOrReplaceAndOrder(
            listOf(
                lockerEntry(face, systemApp = true), lockerEntry(otherFace, systemApp = true, orderIndex = 1),
                lockerEntry(app, systemApp = true).copy(type = "watchapp"),
                lockerEntry(otherApp, systemApp = true, orderIndex = 1).copy(type = "watchapp"),
            ),
            syncLimit = 10,
        )
        val locker = object : LockerEntryRealDao by real {
            override fun getAppOrderFlow(type: String, limit: Int) =
                real.getAppOrderFlow(type, limit).onStart { if (type == "watchapp") beforeTheAppsAreRead() }
        }
        val order = AppOrderManager(
            PebbleSocketIdentifier("watch"), settings, locker, ConnectionCoroutineScope(backgroundScope.coroutineContext),
            WatchConfigFlow(MutableStateFlow(LibPebbleConfig())), AppReorderService(watch), RealTimeProvider(), Json,
        )
        order.init(forceResend = false)
        advanceTimeBy(5.seconds)
        assertEquals(listOf(app, otherApp, face, otherFace), sent.last())
        body(real, order)
        database.close()
    }

    @Test
    fun anOrderChangedWhileAnotherIsBeingReadIsTheLastSent() = test { locker, order ->
        beforeTheAppsAreRead = {
            locker.setOrder(otherFace, 0, syncLimit = 10)
            delay(1.seconds)
        }
        backgroundScope.launch { order.resendOrder() }
        advanceTimeBy(5.seconds)

        assertEquals(listOf(app, otherApp, otherFace, face), sent.last())
    }

    @Test
    fun changesOfBothOrdersAreSentOneAfterTheOther() = test { locker, _ ->
        locker.setOrder(otherFace, 0, syncLimit = 10)
        locker.setOrder(otherApp, 0, syncLimit = 10)
        advanceTimeBy(5.seconds)
        locker.setOrder(app, 0, syncLimit = 10)
        locker.setOrder(face, 0, syncLimit = 10)
        advanceTimeBy(5.seconds)

        assertEquals(listOf(app, otherApp, face, otherFace), sent.last())
    }

    @Test
    fun anOrderForgottenWhileItIsBeingSentStaysForgotten() = test { locker, order ->
        locker.setOrder(otherFace, 0, syncLimit = 10)
        advanceTimeBy(500.milliseconds)

        order.forgetSentOrder()

        advanceTimeBy(5.seconds)
        assertEquals(emptySet(), settings.keys)
    }
}
