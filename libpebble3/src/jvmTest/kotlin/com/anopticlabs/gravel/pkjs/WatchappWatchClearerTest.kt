package com.anopticlabs.gravel.pkjs

import com.russhwolf.settings.MapSettings
import coredev.BlobDatabase
import io.rebble.libpebblecommon.LibPebbleConfig
import io.rebble.libpebblecommon.LibPebbleConfigFlow
import io.rebble.libpebblecommon.NotificationConfigFlow
import io.rebble.libpebblecommon.WatchConfigFlow
import io.rebble.libpebblecommon.connection.PebbleProtocolHandler
import io.rebble.libpebblecommon.connection.PebbleSocketIdentifier
import io.rebble.libpebblecommon.connection.endpointmanager.AppOrderManager
import io.rebble.libpebblecommon.connection.endpointmanager.blobdb.BlobDB
import io.rebble.libpebblecommon.connection.endpointmanager.blobdb.BlobDbDaos
import io.rebble.libpebblecommon.connection.endpointmanager.blobdb.RealTimeProvider
import io.rebble.libpebblecommon.database.entity.KnownWatchItem
import io.rebble.libpebblecommon.database.entity.LockerEntry
import io.rebble.libpebblecommon.database.entity.LockerEntrySyncEntity
import io.rebble.libpebblecommon.database.entity.TimelinePinSyncEntity
import io.rebble.libpebblecommon.database.entity.TransportType
import io.rebble.libpebblecommon.database.entity.buildTimelinePin
import io.rebble.libpebblecommon.di.ConnectionCoroutineScope
import io.rebble.libpebblecommon.di.PlatformConfig
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.packets.AppMessage
import io.rebble.libpebblecommon.packets.AppReorderRequest
import io.rebble.libpebblecommon.packets.AppRunStateMessage.AppRunStateRequest
import io.rebble.libpebblecommon.packets.AppRunStateMessage.AppRunStateStart
import io.rebble.libpebblecommon.packets.AppRunStateMessage.AppRunStateStop
import io.rebble.libpebblecommon.packets.blobdb.BlobCommand
import io.rebble.libpebblecommon.packets.blobdb.BlobResponse
import io.rebble.libpebblecommon.packets.blobdb.BlobResponse.BlobStatus
import io.rebble.libpebblecommon.packets.blobdb.TimelineItem
import io.rebble.libpebblecommon.PacketPriority
import io.rebble.libpebblecommon.protocolhelpers.PebblePacket
import io.rebble.libpebblecommon.services.AppReorderService
import io.rebble.libpebblecommon.services.FirmwareVersion
import io.rebble.libpebblecommon.services.app.AppRunStateService
import io.rebble.libpebblecommon.services.appmessage.AppMessageService
import io.rebble.libpebblecommon.services.blobdb.BlobDBService
import io.rebble.libpebblecommon.structmapper.SUUID
import io.rebble.libpebblecommon.structmapper.StructMapper
import io.rebble.libpebblecommon.util.DataBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

private val BUILT_IN_WATCHFACE = Uuid.parse("8f3c8686-31a1-4f5f-91f5-01600c9bdc59")
private val LAUNCHER = Uuid.parse("dec0424c-0625-4878-b1f2-147e57e83688")
private val APP_FETCH = Uuid.parse("674271bc-f4fa-4536-97f3-8849a5ba75a4")
private const val WATCH = "watch"

/**
 * A watch's app list, as PebbleOS v4.48.4 keeps it (app_db.c, app_install_manager.c). Its apps are watchfaces, but for
 * [watchapps]. Each added app gets a new number. A change is answered whatever becomes of its work, which waits for the running app and
 * the worker it closes, and is skipped while the work of an earlier change is under way. Only a removal deletes what an
 * app stored, with up to three of its pins; the app's glance stays. The chosen watchface is forgotten when the watch
 * looks for it and does not have it (prefs.c, watchface_get_default_install_id). A watchface it has to kill when it is
 * told to stop is started again (app_manager.c, prv_app_show_crash_ui).
 */
private class SimulatedWatch(private val scope: CoroutineScope) : PebbleProtocolHandler {
    override val inboundMessages = MutableSharedFlow<PebblePacket>(extraBufferCapacity = 100)
    override val rawInboundMessages = emptyFlow<ByteArray>()

    val apps = mutableMapOf<Uuid, Int>()
    val storage = mutableSetOf<Uuid>()
    val glances = mutableSetOf<Uuid>()
    val watchapps = mutableSetOf<Uuid>()
    val hidden = mutableSetOf<Uuid>()

    /** Each pin with its app. */
    val pins = mutableMapOf<Uuid, Uuid>()
    var menu = emptyList<Int?>()
    var running: Uuid? = null
        private set

    /** The app whose worker runs. */
    var worker: Uuid? = null
    val launches = mutableListOf<Uuid>()
    val removals = mutableListOf<Uuid>()

    /** The commands that changed its apps or pins, by name. */
    val commands = mutableListOf<String>()
    var refusedRemovals = 0
    var neverRemoves: Uuid? = null
    var glanceAnswer = BlobStatus.Success
    var refusedInserts = 0
    var unansweredInserts = 0
    var unansweredGlances = 0
    var lostRemovals = 0
    var unansweredRemovals = 0
    var unreportedCloses = 0
    var unreportedStarts = 0

    /** Until a command takes effect, and until the watch reports the start after a kill. */
    var commandTime = Duration.ZERO
    var restartReportTime = Duration.ZERO

    /** For an app in [notLoaded], as each is that was added since the watch last ran it. */
    var loadTime = Duration.ZERO

    /** From the start of a loading until what the watch shows has made room for the loading screen. */
    var leaveTime = Duration.ZERO
    var missesALoad = false
    var failsALoad = false
    val notLoaded = mutableSetOf<Uuid>()
    var appCloseTime = 2.seconds
    var workerCloseTime = LONGEST_CLOSE
    var startsApps = true
    var whenClosed: () -> Unit = {}
    var beforeRemoved: () -> Unit = {}
    var whenRemoved: () -> Unit = {}
    var whenAdded: () -> Unit = {}
    var whenLaunched: () -> Unit = {}
    private var chosenFace = BUILT_IN_WATCHFACE
    private var launcherLimit: Job? = null
    private var work: Job? = null
    private var nextNumber = 1
    private var loading: Uuid? = null

    /** What the loading screen opens at the end of the next loading. */
    private var screenFor: Uuid? = null

    fun add(app: Uuid) {
        apps[app] = nextNumber++
        storage += app
        glances += app
    }

    fun run(app: Uuid, reportAfter: Duration = Duration.ZERO) {
        if (app in notLoaded && loadTime > Duration.ZERO) return load(app)
        running?.takeIf { it != app }?.let { inboundMessages.tryEmit(AppRunStateStop(it)) }
        running = app
        if (unreportedStarts > 0) {
            unreportedStarts--
        } else if (reportAfter == Duration.ZERO) {
            inboundMessages.tryEmit(AppRunStateStart(app))
        } else {
            scope.launch {
                delay(reportAfter)
                if (running == app) inboundMessages.tryEmit(AppRunStateStart(app))
            }
        }
        launcherLimit?.cancel()
        if (app == LAUNCHER) {
            launcherLimit = scope.launch {
                delay(LAUNCHER_LIMIT)
                run(face())
            }
        } else if (app != APP_FETCH && app !in watchapps) {
            chosenFace = app
        }
    }

    // One loading at a time, and one screen. The screen takes the end of any loading for that of its app, and goes by the
    // first end it hears of (services/app_fetch_endpoint/service.c, app_fetch_binaries; apps/system/app_fetch_ui.c).
    private fun load(app: Uuid) {
        if (loading == null) {
            loading = app
            scope.launch {
                delay(loadTime)
                loading = null
                val failed = failsALoad.also { failsALoad = false }
                if (!failed) notLoaded -= app
                val missed = missesALoad.also { missesALoad = false }
                if (missed || running != APP_FETCH) return@launch
                val next = screenFor
                screenFor = null
                if (!failed && next != null) run(next)
            }
        }
        val shown = running
        if (shown == APP_FETCH) return
        if (leaveTime == Duration.ZERO) return openScreen(app)
        scope.launch {
            delay(leaveTime)
            if (running == shown) openScreen(app)
        }
    }

    private fun openScreen(app: Uuid) {
        screenFor = app
        run(APP_FETCH)
    }

    fun sendMessage(app: Uuid) = inboundMessages.tryEmit(AppMessage.AppMessagePush(uuid = app))

    private fun face(): Uuid {
        if (chosenFace !in apps) chosenFace = BUILT_IN_WATCHFACE
        return chosenFace
    }

    // The watch leaves a watchface for the launcher, unless it no longer lists that (system_app_state_machine.c).
    private fun appAfter(app: Uuid) = if (app in apps && app !in watchapps) LAUNCHER else face()

    override suspend fun send(message: ByteArray, priority: PacketPriority) = error("not used")

    override suspend fun send(message: PebblePacket, priority: PacketPriority) {
        when (message) {
            is BlobCommand -> {
                if (message.database.get() == BlobDatabase.AppGlance.id && unansweredGlances > 0) return Unit.also { unansweredGlances-- }
                val removal = message is BlobCommand.DeleteCommand && message.database.get() == BlobDatabase.App.id
                if (removal && lostRemovals > 0) return Unit.also { lostRemovals-- }
                if (commandTime == Duration.ZERO) answer(message, removal) else scope.launch { delay(commandTime); answer(message, removal) }
            }
            is AppRunStateRequest -> running?.let { inboundMessages.tryEmit(AppRunStateStart(it)) }
            is AppRunStateStart -> message.uuid.get().let { app ->
                launches += app
                if (startsApps && app in apps && app != running) run(app)
                whenLaunched()
            }
            is AppRunStateStop -> message.uuid.get().takeIf { it == running && it in apps }?.let { app ->
                scope.launch { closeApp(app, minOf(appCloseTime, LONGEST_CLOSE), appAfter(app)) }
            }
            is AppReorderRequest -> menu = message.appList.list.map { apps[it.get()] }
        }
    }

    private fun answer(command: BlobCommand, removal: Boolean) {
        val response = BlobResponse(handle(command)).apply { token.set(command.token.get()) }
        if (command is BlobCommand.InsertCommand && unansweredInserts > 0) return Unit.also { unansweredInserts-- }
        if (removal && unansweredRemovals > 0) return Unit.also { unansweredRemovals-- }
        scope.launch {
            delay(ANSWER_TIME)
            inboundMessages.tryEmit(response)
        }
    }

    private fun handle(command: BlobCommand): BlobStatus = when (command.database.get()) {
        BlobDatabase.App.id -> handleApp(command)
        BlobDatabase.Pin.id -> BlobStatus.Success.also {
            when (command) {
                is BlobCommand.InsertCommand -> {
                    commands += "pin"
                    // The item's ID, then its parent's.
                    pins[uuid(command.targetKey.get())] = uuid(command.targetValue.get().copyOfRange(16, 32))
                }
                is BlobCommand.DeleteCommand -> {
                    commands += "unpin"
                    pins -= uuid(command.targetKey.get())
                }
                is BlobCommand.ClearCommand -> pins.clear()
            }
        }
        BlobDatabase.AppGlance.id -> glanceAnswer.also {
            when (command) {
                is BlobCommand.DeleteCommand -> glances -= uuid(command.targetKey.get())
                is BlobCommand.ClearCommand -> glances.clear()
            }
        }
        else -> BlobStatus.Success
    }

    private fun handleApp(command: BlobCommand): BlobStatus {
        when (command) {
            is BlobCommand.InsertCommand -> {
                if (refusedInserts > 0) return BlobStatus.TryLater.also { refusedInserts-- }
                commands += "add"
                val app = uuid(command.targetKey.get())
                // The flags follow the UUID; bit 1 hides the app (pebble_process_info.h).
                if (command.targetValue.get()[16].toInt() and 2 != 0) hidden += app else hidden -= app
                if (app in apps) {
                    workOn(setOf(app))
                } else {
                    apps[app] = nextNumber++
                    notLoaded += app
                    workOn(emptySet())
                }
                whenAdded()
            }
            is BlobCommand.DeleteCommand -> {
                if (refusedRemovals > 0) return BlobStatus.TryLater.also { refusedRemovals-- }
                val app = uuid(command.targetKey.get())
                if (app == neverRemoves) return BlobStatus.TryLater
                beforeRemoved()
                apps.remove(app) ?: return BlobStatus.KeyDoesNotExist
                removals += app
                commands += "remove"
                workOn(setOf(app)) {
                    storage -= app
                    pins -= pins.filterValues { it == app }.keys.take(PINS_PER_REMOVAL)
                }
                // The launcher names the chosen watchface when it builds its list (app_glance_watchfaces.c).
                if (running == LAUNCHER) face()
                whenRemoved()
            }
            is BlobCommand.ClearCommand -> {
                commands += "clear"
                val all = apps.keys.toSet()
                apps.clear()
                workOn(all)
            }
        }
        return BlobStatus.Success
    }

    private fun workOn(changed: Set<Uuid>, then: () -> Unit = {}) {
        if (work?.isActive == true) return
        val app = running?.takeIf { it in changed }
        val itsWorker = worker?.takeIf { it in changed }
        // One timer limits both, and the first to end stops it (process_manager.c, process_manager_process_cleanup).
        val appTime = if (itsWorker == null) minOf(appCloseTime, LONGEST_CLOSE) else appCloseTime
        val workerTime = if (app != null && appCloseTime < LONGEST_CLOSE) workerCloseTime else minOf(workerCloseTime, LONGEST_CLOSE)
        val next = app?.let(::appAfter)
        work = scope.launch {
            coroutineScope {
                if (app != null) launch { closeApp(app, appTime, next!!) }
                if (itsWorker != null) {
                    launch {
                        delay(workerTime)
                        worker = null
                    }
                }
            }
            delay(WORK_TIME)
            then()
        }
    }

    private suspend fun closeApp(app: Uuid, time: Duration, next: Uuid) {
        delay(time)
        if (running != app) return
        val restarts = time > END_LIMIT && app in apps && app !in watchapps
        running = null
        if (unreportedCloses > 0) {
            unreportedCloses--
            running = next
            return
        }
        inboundMessages.tryEmit(AppRunStateStop(app))
        whenClosed()
        scope.launch {
            delay(NEXT_APP_TIME)
            if (running != null) return@launch
            run(if (restarts) LAUNCHER else next)
            if (restarts) {
                delay(RESTART_TIME)
                if (running == LAUNCHER) run(face(), restartReportTime)
            }
        }
    }

    private fun uuid(key: UByteArray) = SUUID(StructMapper(), Uuid.NIL).apply { fromBytes(DataBuffer(key)) }.get()

    private companion object {
        /** For an app or a worker that closes alone: 3 s to end, and 3 s more to leave a system call (process_manager.c). */
        val LONGEST_CLOSE = 6.seconds

        /** For an app to end by itself, before the watch kills it. */
        val END_LIMIT = 3.seconds

        /** app_idle_timeout.h, APP_IDLE_TIMEOUT_LAUNCHER_MS. */
        val LAUNCHER_LIMIT = 30.seconds

        /** timeline_item_storage.c, MAX_CHILDREN_PER_PIN. */
        const val PINS_PER_REMOVAL = 3

        // Not measured on a watch. A real one deletes the storage before the next app runs (app_manager.c, prv_app_switch).
        val ANSWER_TIME = 100.milliseconds
        val RESTART_TIME = 80.milliseconds
        val WORK_TIME = 600.milliseconds
        val NEXT_APP_TIME = 500.milliseconds
    }
}

/** A watch cleared for a reset app, over the real locker sync and database. */
class WatchappWatchClearerTest {
    private val app = Uuid.parse("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")
    private val other = Uuid.parse("1b2c3d4e-5f6a-4b7c-9d8e-0f1a2b3c4d5e")

    private class Setup(private val test: TestScope) {
        val database = test.testDatabase()
        val store = FakeWatchesToClearStore()
        var gate = WatchappSessionGate(store)
        val watch = SimulatedWatch(test.backgroundScope)
        val withWorker = mutableSetOf<Uuid>()
        private val settings = MapSettings()
        private var connection: CoroutineScope? = null
        lateinit var messages: AppMessageService

        fun disconnect() = connection!!.cancel()

        suspend fun knowWatch(identifier: String, serial: String = SERIAL) = database.knownWatchDao().insertOrUpdate(
            KnownWatchItem(identifier, TransportType.Socket, name = "", runningFwVersion = "", serial, connectGoal = false),
        )

        /** Puts [entries] in the locker and on the watch, as an earlier connection left them. */
        suspend fun install(vararg entries: LockerEntry) {
            val locker = database.lockerEntryDao()
            locker.insertOrReplaceAndOrder(entries.toList(), syncLimit = 10)
            entries.forEach { watch.add(it.id) }
            locker.dirtyRecordsForWatchInsert(WATCH, Clock.System.now().toEpochMilliseconds(), insertOnlyAfterMs = -1).first().forEach {
                locker.markSyncedToWatch(LockerEntrySyncEntity(it.record.id, WATCH, it.recordHashcode))
            }
        }

        /** Connects the watch and lets everything due in the next minutes happen. */
        suspend fun connect(wiped: Boolean = false, serial: String = SERIAL) {
            val scope = ConnectionCoroutineScope(test.backgroundScope.coroutineContext + Job(test.backgroundScope.coroutineContext[Job]))
            connection = scope
            val identifier = PebbleSocketIdentifier(WATCH)
            val config = MutableStateFlow(LibPebbleConfig())
            val service = BlobDBService(watch, scope).apply { init() }
            val runState = AppRunStateService(watch, scope).apply { init() }
            val daos = BlobDbDaos(
                database.lockerEntryDao(), database.timelineNotificationDao(), database.timelinePinDao(),
                database.timelineReminderDao(), database.notificationAppDao(), database.healthSettingsDao(),
                database.healthStatDao(), database.vibePatternDao(), PlatformConfig(syncNotificationApps = false),
                database.watchPrefDao(), database.weatherAppDao(), database.appPrefsDao(), database.notificationRuleDao(),
            )
            val blobDb = BlobDB(
                scope, service, identifier, daos, RealTimeProvider(), NotificationConfigFlow(config), settings, LibPebbleConfigFlow(config),
            )
            val order = AppOrderManager(
                identifier, settings, database.lockerEntryDao(), scope, WatchConfigFlow(config), AppReorderService(watch), RealTimeProvider(), Json,
            )
            settle(1.seconds)
            watch.running?.let(watch::run)
            messages = AppMessageService(watch, scope).apply { init() }
            blobDb.init(WatchType.BASALT, unfaithful = wiped, previouslyConnected = !wiped, capabilities = emptySet(), FIRMWARE)
            WatchappWatchClearer(
                identifier, gate, blobDb, database.lockerEntryDao(), database.timelinePinDao(), database.knownWatchDao(), runState, messages, order,
                { flag, entry -> flag == WatchappFlag.HasWorker && entry.id in withWorker }, scope,
            ).init(WatchType.BASALT, serial)
            order.init(forceResend = wiped)
            settle()
        }

        fun settle(time: Duration = 5.minutes) = test.advanceTimeBy(time)
    }

    private fun test(body: suspend TestScope.(Setup) -> Unit) = runTest {
        val setup = Setup(this)
        try {
            setup.install(lockerEntry(app, orderIndex = 0), lockerEntry(other, orderIndex = 1))
            body(setup)
        } finally {
            setup.database.close()
        }
    }

    @Test
    fun theRunningAppIsClearedAddedBackAndStartedAgain() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        val before = setup.watch.apps.getValue(app)

        setup.gate.requireClear(app, setOf(WATCH))
        assertNull(setup.gate.allowedNow(app, WATCH))
        val storedWhenLetIn = backgroundScope.async {
            setup.gate.awaitAllowed(app, WATCH)
            setup.watch.storage.toSet()
        }
        setup.settle()

        assertEquals(setOf(other), storedWhenLetIn.await())
        assertTrue(setup.watch.apps.getValue(app) > before)
        assertEquals(app, setup.watch.running)
        assertEquals(listOf(app), setup.watch.launches)
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
        assertEquals(listOf(setup.watch.apps[app], setup.watch.apps[other]), setup.watch.menu)
        assertEquals(listOf(app), setup.watch.removals)
    }

    @Test
    fun anAppThatIsNotRunningIsNotStarted() = test { setup ->
        setup.watch.run(BUILT_IN_WATCHFACE)
        setup.connect()

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()

        assertEquals(setOf(other), setup.watch.storage)
        assertTrue(app in setup.watch.apps)
        assertEquals(emptyList(), setup.watch.launches)
        assertEquals(BUILT_IN_WATCHFACE, setup.watch.running)
    }

    @Test
    fun aWatchThatWasAwayIsClearedWhenItConnects() = test { setup ->
        setup.gate.requireClear(app, setOf(WATCH, "another"))
        setup.watch.run(app)

        setup.connect()

        assertEquals(setOf(other), setup.watch.storage)
        assertEquals(app, setup.watch.running)
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
        assertNull(setup.gate.allowedNow(app, "another"))
    }

    @Test
    fun aWatchWhoseAppsWereWipedLosesTheStorageToo() = test { setup ->
        setup.gate.requireClear(app, setOf(WATCH))

        setup.connect(wiped = true)

        assertEquals("clear", setup.watch.commands.first())
        assertEquals(setOf(other), setup.watch.storage)
        assertEquals(setOf(app, other), setup.watch.apps.keys)
    }

    @Test
    fun aRefusedRemovalIsTriedAgainAndTheAppWaits() = test { setup ->
        setup.connect()
        setup.watch.refusedRemovals = 2

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle(45.seconds)
        assertTrue(app in setup.watch.storage)
        assertNull(setup.gate.allowedNow(app, WATCH))

        setup.settle(25.seconds)
        assertEquals(setOf(other), setup.watch.storage)
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
        assertTrue(app in setup.watch.apps)
        assertEquals(emptyList(), setup.watch.launches)
    }

    @Test
    fun anAppRemovedMeanwhileIsNotAddedBack() = test { setup ->
        setup.connect()
        setup.database.lockerEntryDao().markForDeletion(app)

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()

        assertEquals(setOf(other), setup.watch.storage)
        assertEquals(setOf(other), setup.watch.apps.keys)
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
    }

    @Test
    fun twoAppsAreBothClearedThoughTheFirstClosesSlowly() = test { setup ->
        setup.withWorker += app
        setup.watch.run(app)
        setup.watch.worker = app
        setup.gate.requireClear(app, setOf(WATCH))
        setup.gate.requireClear(other, setOf(WATCH))

        setup.connect()

        assertEquals(emptySet(), setup.watch.storage)
        assertEquals(setOf(app, other), setup.watch.apps.keys)
        assertEquals(app, setup.watch.running)
    }

    @Test
    fun aWatchWipedWhileTheAppRunsLosesTheStorageToo() = test { setup ->
        setup.watch.run(app)
        setup.watch.worker = app
        setup.gate.requireClear(app, setOf(WATCH))

        setup.connect(wiped = true)

        assertEquals(setOf(other), setup.watch.storage)
        assertTrue(app in setup.watch.apps)
    }

    @Test
    fun theStorageOfAnAppTheWatchNoLongerListsIsCleared() = test { setup ->
        setup.connect()
        setup.watch.apps -= app
        setup.watch.refusedInserts = 1
        setup.database.lockerEntryDao().markForDeletion(app)

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()

        assertEquals(setOf(other), setup.watch.storage)
        assertEquals(setOf(other), setup.watch.apps.keys)
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
        assertEquals(setOf(app), setup.watch.hidden)
    }

    @Test
    fun anAppTheWatchDoesNotTakeBackAtOnceIsAddedLaterAndStarted() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.refusedInserts = 1

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle(25.seconds)
        assertTrue(app !in setup.watch.apps)
        assertNull(setup.gate.allowedNow(app, WATCH))

        setup.settle()
        assertTrue(app in setup.watch.apps)
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
        assertEquals(app, setup.watch.running)
    }

    @Test
    fun anAppOpenedAgainBeforeItsRemovalIsKeptOutUntilItHasClosed() = test { setup ->
        setup.withWorker += app
        setup.watch.run(app)
        setup.watch.worker = app
        setup.connect()
        setup.watch.workerCloseTime = 100.milliseconds
        setup.watch.appCloseTime = 20.seconds
        setup.watch.beforeRemoved = { setup.watch.run(app) }

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle(15.seconds)
        assertEquals(listOf(app), setup.watch.removals)
        assertEquals(app, setup.watch.running)
        assertNull(setup.gate.allowedNow(app, WATCH))

        setup.settle()
        assertEquals(setOf(other), setup.watch.storage)
        assertEquals(app, setup.watch.running)
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
    }

    @Test
    fun aPinSentAfterAnAppWithAWorkerIsBackStays() = test { setup ->
        setup.withWorker += app
        setup.connect()
        setup.watch.worker = app
        val pin = buildTimelinePin(app, Clock.System.now()) { layout = TimelineItem.Layout.GenericPin }
        setup.watch.whenAdded = { backgroundScope.launch { setup.database.timelinePinDao().insertOrReplace(pin) } }

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()

        assertEquals(setOf(pin.itemId), setup.watch.pins.keys)
        assertEquals(setOf(other), setup.watch.storage)
    }

    @Test
    fun aRemovalWaitsForWhatAnEarlierConnectionLeftUnderWay() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.appCloseTime = 5.seconds
        setup.database.lockerEntryDao().markForDeletion(app)
        setup.settle(200.milliseconds)
        assertEquals(listOf(app), setup.watch.removals)
        setup.disconnect()

        setup.gate.requireClear(other, setOf(WATCH))
        setup.connect()

        assertEquals(emptySet(), setup.watch.storage)
        assertTrue(other in setup.watch.apps)
    }

    @Test
    fun aRemovalWaitsForAnUpdateOfTheRunningApp() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.appCloseTime = 5.seconds
        setup.watch.commands.clear()
        setup.database.lockerEntryDao().insertOrReplace(lockerEntry(app).copy(version = "2.0"))
        setup.settle(200.milliseconds)
        assertEquals(listOf("add"), setup.watch.commands)

        setup.gate.requireClear(other, setOf(WATCH))
        setup.settle()

        assertEquals(setOf(app), setup.watch.storage)
        assertTrue(other in setup.watch.apps)
    }

    @Test
    fun aRemovalWaitsForTheRemovalOfTheRunningApp() = test { setup ->
        setup.watch.run(app)
        setup.watch.worker = app
        setup.connect()
        setup.watch.commands.clear()
        setup.database.lockerEntryDao().markForDeletion(app)
        setup.settle(200.milliseconds)
        assertEquals(listOf("remove"), setup.watch.commands)

        setup.gate.requireClear(other, setOf(WATCH))
        setup.settle()

        assertEquals(emptySet(), setup.watch.storage)
        assertEquals(setOf(other), setup.watch.apps.keys)
    }

    @Test
    fun aConnectionThatEndsBeforeTheAppIsBackStartsOverAtTheNext() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.whenRemoved = setup::disconnect

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()
        assertTrue(app !in setup.watch.apps)
        assertEquals(BUILT_IN_WATCHFACE, setup.watch.running)

        setup.watch.whenRemoved = {}
        setup.connect()
        assertEquals(setOf(other), setup.watch.storage)
        assertEquals(app, setup.watch.running)
        assertEquals(listOf(app), setup.watch.launches)
        assertEquals(listOf(setup.watch.apps.getValue(app), setup.watch.apps.getValue(other)), setup.watch.menu)
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
    }

    @Test
    fun anAppOpenedMeanwhileIsNotReplaced() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.whenAdded = { setup.watch.run(other) }

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()

        assertEquals(other, setup.watch.running)
        assertEquals(emptyList(), setup.watch.launches)
    }

    @Test
    fun theOrderAConnectionDidNotSendIsSentByTheNext() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.whenLaunched = setup::disconnect
        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()

        setup.connect()

        assertEquals(listOf(app), setup.watch.removals)
        assertEquals(listOf(setup.watch.apps.getValue(app), setup.watch.apps.getValue(other)), setup.watch.menu)
    }

    // A pin sent before the watch has removed the app would be deleted with it.
    @Test
    fun noOtherCommandComesBetweenTheRemovalAndTheReturn() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.commands.clear()
        val pin = buildTimelinePin(app, Clock.System.now()) { layout = TimelineItem.Layout.GenericPin }
        setup.watch.whenClosed = { backgroundScope.launch { setup.database.timelinePinDao().insertOrReplace(pin) } }

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()

        assertEquals(listOf("remove", "add", "pin"), setup.watch.commands)
    }

    @Test
    fun aPinTheAppAddedSinceTheResetComesBack() = test { setup ->
        setup.connect()
        setup.watch.refusedRemovals = 1
        setup.gate.requireClear(app, setOf(WATCH))
        val pin = buildTimelinePin(app, Clock.System.now()) { layout = TimelineItem.Layout.GenericPin }
        setup.database.timelinePinDao().insertOrReplace(pin)
        setup.settle(20.seconds)
        assertEquals(setOf(pin.itemId), setup.watch.pins.keys)
        assertEquals(emptyList(), setup.watch.removals)

        setup.settle()

        assertEquals(listOf(app), setup.watch.removals)
        assertEquals(setOf(pin.itemId), setup.watch.pins.keys)
    }

    @Test
    fun anotherAppsPinAndAnotherWatchsRecordStay() = test { setup ->
        val dao = setup.database.timelinePinDao()
        val pins = listOf(app, other).map { buildTimelinePin(it, Clock.System.now()) { layout = TimelineItem.Layout.GenericPin } }
        pins.forEach { dao.insertOrReplace(it) }
        dao.markSyncedToWatch(TimelinePinSyncEntity(pins.first().itemId, "another", watchSynchHashcode = 0))
        setup.connect()
        setup.watch.commands.clear()

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()

        assertEquals(listOf("remove", "add", "pin"), setup.watch.commands)
        assertEquals(pins.map { it.itemId }.toSet(), setup.watch.pins.keys)
        assertTrue(dao.existsOnWatch("another", pins.first().itemId).first())
    }

    @Test
    fun anAppBeyondTheSyncLimitIsNotLeftOnTheWatch() = test { setup ->
        setup.connect()
        setup.database.lockerEntryDao().insertOrReplaceAndOrder(
            listOf(lockerEntry(app, orderIndex = 0), lockerEntry(other, orderIndex = 1)), syncLimit = 1,
        )
        setup.settle()
        assertEquals(setOf(app), setup.watch.apps.keys)

        setup.gate.requireClear(other, setOf(WATCH))
        setup.settle()

        assertEquals(setOf(app), setup.watch.apps.keys)
        assertEquals(other, setup.gate.allowedNow(other, WATCH))
    }

    @Test
    fun anAppThatDoesNotStartHoldsUpNeitherPinsNorTheOrder() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.startsApps = false
        val pin = buildTimelinePin(app, Clock.System.now()) { layout = TimelineItem.Layout.GenericPin }
        setup.watch.whenLaunched = { backgroundScope.launch { setup.database.timelinePinDao().insertOrReplace(pin) } }

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle(30.seconds)
        assertEquals(listOf(app), setup.watch.launches)
        assertEquals(setOf(pin.itemId), setup.watch.pins.keys)

        setup.settle()
        assertEquals(listOf(setup.watch.apps[app], setup.watch.apps[other]), setup.watch.menu)
    }

    @Test
    fun aSecondAppIsClearedThoughTheFirstTakesLongToClose() = test { setup ->
        setup.withWorker += app
        setup.watch.run(app)
        setup.watch.worker = app
        setup.connect()
        setup.watch.workerCloseTime = 100.milliseconds
        setup.watch.appCloseTime = 9.seconds

        setup.gate.requireClear(app, setOf(WATCH))
        setup.gate.requireClear(other, setOf(WATCH))
        setup.settle()

        assertEquals(emptySet(), setup.watch.storage)
    }

    @Test
    fun aSecondAppIsClearedThoughAWorkerTakesLongToClose() = test { setup ->
        setup.withWorker += app
        setup.watch.run(app)
        setup.watch.worker = app
        setup.connect()
        setup.watch.workerCloseTime = 20.seconds
        setup.watch.appCloseTime = 100.milliseconds

        setup.gate.requireClear(app, setOf(WATCH))
        setup.gate.requireClear(other, setOf(WATCH))
        setup.settle()

        assertEquals(emptySet(), setup.watch.storage)
    }

    @Test
    fun anAppOpenedRightAfterTheCloseIsNotReplaced() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.whenClosed = {
            backgroundScope.launch {
                delay(700.milliseconds)
                setup.watch.run(other)
            }
        }

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()

        assertEquals(other, setup.watch.running)
        assertEquals(emptyList(), setup.watch.launches)
    }

    @Test
    fun anAppTheUserClosedAfterARefusedRemovalIsNotStarted() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.refusedRemovals = 1

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle(10.seconds)
        setup.watch.run(other)
        setup.settle()

        assertEquals(other, setup.watch.running)
        assertEquals(emptyList(), setup.watch.launches)
    }

    @Test
    fun theAppsGlanceGoesToo() = test { setup ->
        setup.connect()

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()

        assertEquals(setOf(other), setup.watch.glances)
    }

    @Test
    fun allPinsGoThoughTheConnectionEndsRightAfterTheClear() = test { setup ->
        val dao = setup.database.timelinePinDao()
        repeat(10) { dao.insertOrReplace(buildTimelinePin(app, Clock.System.now()) { layout = TimelineItem.Layout.GenericPin }) }
        setup.connect()
        assertEquals(10, setup.watch.pins.size)

        dao.markAllForDeletionByParentIdsWithReminders(listOf(app), setup.database.timelineReminderDao())
        setup.gate.requireClear(app, setOf(WATCH))
        while (setup.gate.allowedNow(app, WATCH) == null) setup.settle(10.milliseconds)
        setup.settle(50.milliseconds)
        setup.disconnect()
        setup.settle()
        setup.connect()

        assertEquals(emptySet(), setup.watch.pins.keys)
    }

    @Test
    fun aWatchWithoutLauncherTextsIsClearedToo() = test { setup ->
        setup.connect()
        setup.watch.glanceAnswer = BlobStatus.InvalidDatabaseID

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle(20.seconds)

        assertEquals(setOf(other), setup.watch.storage)
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
    }

    @Test
    fun aGlanceWhoseDeletionWasNotAnsweredGoesAtTheNextTry() = test { setup ->
        setup.connect()
        setup.watch.unansweredGlances = 1

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()

        assertEquals(setOf(other), setup.watch.glances)
        assertTrue(app in setup.watch.apps)
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
    }

    @Test
    fun anAppRemovedDuringItsClearLeavesNoRecord() = test { setup ->
        setup.connect()
        val locker = setup.database.lockerEntryDao()
        setup.watch.whenRemoved = { backgroundScope.launch { locker.markForDeletion(app) } }

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()

        assertEquals(setOf(other), setup.watch.apps.keys)
        assertFalse(locker.existsOnWatch(WATCH, app).first())
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
    }

    @Test
    fun aClearThatCouldNotBeStoredIsStoredLater() = test { setup ->
        setup.connect()
        setup.gate.requireClear(app, setOf(WATCH))
        setup.store.fails = true
        setup.settle()
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
        assertEquals(setOf(app), setup.store.saved.keys)

        setup.store.fails = false
        setup.settle()

        assertEquals(emptyMap(), setup.store.saved)
    }

    @Test
    fun whatTheAppSentBeforeItsRemovalIsDropped() = test { setup ->
        setup.watch.run(app)
        setup.connect()

        setup.gate.requireClear(app, setOf(WATCH))
        repeat(2) { setup.watch.sendMessage(app) }
        setup.watch.sendMessage(other)
        setup.settle()

        assertNull(withTimeoutOrNull(1.seconds) { setup.messages.inboundAppMessages(app).first() })
        assertEquals(other, setup.messages.inboundAppMessages(other).first().uuid)
    }

    @Test
    fun aWatchappIsStartedAgainOverTheWatchface() = test { setup ->
        setup.install(lockerEntry(app).copy(type = "watchapp"))
        setup.watch.watchapps += app
        setup.watch.run(other)
        setup.watch.run(app)
        setup.connect()

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle(BlobDB.APPS_QUIET_TIME)

        assertEquals(listOf(app), setup.watch.launches)
        assertEquals(app, setup.watch.running)
        assertEquals(setOf(other), setup.watch.storage)
    }

    @Test
    fun aWatchappIsNotStartedByTheNextConnection() = test { setup ->
        setup.install(lockerEntry(app).copy(type = "watchapp"))
        setup.watch.watchapps += app
        setup.watch.run(app)
        setup.connect()
        setup.watch.whenRemoved = setup::disconnect
        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()
        setup.watch.whenRemoved = {}

        setup.connect()

        assertTrue(app in setup.watch.apps)
        assertEquals(BUILT_IN_WATCHFACE, setup.watch.running)
        assertEquals(emptyList(), setup.watch.launches)
    }

    @Test
    fun aWatchfaceTheConnectionDidNotSeeStartIsStartedByTheNext() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.startsApps = false
        setup.watch.whenLaunched = setup::disconnect
        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()
        assertEquals(BUILT_IN_WATCHFACE, setup.watch.running)

        setup.watch.startsApps = true
        setup.watch.whenLaunched = {}
        setup.connect()

        assertEquals(app, setup.watch.running)
        assertEquals(listOf(app, app), setup.watch.launches)
        assertEquals(listOf(app), setup.watch.removals)
    }

    @Test
    fun theNextConnectionLeavesAnotherWatchfaceAlone() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.whenRemoved = setup::disconnect
        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()
        setup.watch.whenRemoved = {}
        setup.watch.run(other)

        setup.connect()
        setup.watch.run(BUILT_IN_WATCHFACE)
        setup.disconnect()
        setup.connect()

        assertEquals(emptyList(), setup.watch.launches)
        assertEquals(setOf(other), setup.watch.storage)
    }

    @Test
    fun anOrderSentWhileTheAppWasAwayIsSentAgainByTheNextConnection() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.whenRemoved = { backgroundScope.launch { setup.database.lockerEntryDao().setOrder(app, 1, syncLimit = 10) } }
        setup.watch.startsApps = false
        setup.watch.whenLaunched = setup::disconnect
        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()
        assertEquals(listOf(setup.watch.apps[other], null), setup.watch.menu)

        setup.connect()

        assertEquals(listOf(setup.watch.apps[other], setup.watch.apps.getValue(app)), setup.watch.menu)
    }

    @Test
    fun anAppResetWhileAnotherCannotBeClearedDoesNotWaitForIt() = test { setup ->
        setup.connect()
        setup.watch.neverRemoves = app
        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle(5.seconds)

        setup.gate.requireClear(other, setOf(WATCH))
        setup.settle(20.seconds)

        assertEquals(other, setup.gate.allowedNow(other, WATCH))
        assertEquals(setOf(app), setup.watch.storage)
        assertNull(setup.gate.allowedNow(app, WATCH))
    }

    @Test
    fun aWatchIsClearedOnceWhicheverOfItsNamesTheResetNoted() = test { setup ->
        setup.knowWatch("its other Bluetooth")
        setup.knowWatch("another watch", serial = "C000000000CD")
        setup.gate.requireClear(app, setOf("its other Bluetooth", "another watch"))

        setup.connect()
        assertEquals(setOf(other), setup.watch.storage)
        setup.gate.requireClear(app, setOf(WATCH, "its other Bluetooth"))
        setup.settle()
        setup.disconnect()
        setup.connect()

        assertEquals(listOf(app, app), setup.watch.removals)
        assertEquals(app, setup.gate.allowedNow(app, "its other Bluetooth"))
        assertNull(setup.gate.allowedNow(app, "another watch"))
    }

    @Test
    fun watchesWithoutASerialNumberAreNotTakenForOne() = test { setup ->
        setup.knowWatch("another watch", serial = "")
        setup.gate.requireClear(app, setOf("another watch"))

        setup.connect(serial = "")

        assertEquals(emptyList(), setup.watch.removals)
        assertNull(setup.gate.allowedNow(app, "another watch"))
    }

    @Test
    fun anAppWhoseFirstInstallWasNotAnsweredIsBackAfterTheClear() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.unansweredInserts = 1
        setup.database.lockerEntryDao().insertOrReplace(lockerEntry(app).copy(version = "2.0"))
        setup.database.lockerEntryDao().markDeletedFromWatch(LockerEntrySyncEntity(app, WATCH, watchSynchHashcode = 0))
        setup.settle()
        assertTrue(app in setup.watch.apps)

        setup.watch.run(app)
        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()

        assertTrue(app in setup.watch.apps)
        assertEquals(app, setup.watch.running)
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
    }

    private suspend fun TestScope.storageWhenLetIn(setup: Setup): Set<Uuid> {
        val storage = backgroundScope.async {
            setup.gate.awaitAllowed(app, WATCH)
            setup.watch.storage.toSet()
        }
        setup.settle()
        return storage.await()
    }

    @Test
    fun aWatchfaceTheWatchKillsAndStartsAgainIsClearedAndComesBack() {
        for (reportTime in listOf(20, 100, 150, 300)) test { setup ->
            setup.watch.run(app)
            setup.connect()
            setup.watch.commandTime = 100.milliseconds
            setup.watch.appCloseTime = 4.seconds
            setup.watch.restartReportTime = reportTime.milliseconds

            setup.gate.requireClear(app, setOf(WATCH))

            assertEquals(setOf(other), storageWhenLetIn(setup), "start reported after $reportTime ms")
            assertEquals(app, setup.watch.running, "start reported after $reportTime ms")
        }
    }

    @Test
    fun anAppOpenedWhileTheResetOneClosesIsNotReplaced() {
        for (watchapp in listOf(false, true)) test { setup ->
            val opened = Uuid.parse("2c3d4e5f-6a7b-4c8d-8e9f-1a2b3c4d5e6f")
            setup.install(lockerEntry(opened).copy(type = "watchapp"))
            if (watchapp) setup.install(lockerEntry(app).copy(type = "watchapp"))
            setup.watch.watchapps += if (watchapp) setOf(app, opened) else setOf(opened)
            setup.watch.run(app)
            setup.connect()
            setup.gate.requireClear(app, setOf(WATCH))
            setup.settle(1.seconds)
            assertEquals(app, setup.watch.running)

            setup.watch.run(opened)
            setup.settle()

            assertEquals(opened, setup.watch.running, "the reset app is a watchapp: $watchapp")
            assertEquals(emptyList(), setup.watch.launches)
            assertEquals(setOf(other, opened), setup.watch.storage)
        }
    }

    @Test
    fun aWatchappIsStartedAgainThoughTheWatchLoadsItsWatchfaceFirst() {
        for ((loadTime, missed) in listOf(10.seconds to false, 25.seconds to false, 1.seconds to true)) test { setup ->
            setup.install(lockerEntry(app).copy(type = "watchapp"))
            setup.watch.watchapps += app
            setup.watch.run(other)
            setup.watch.run(app)
            setup.connect()
            setup.watch.loadTime = loadTime
            setup.watch.missesALoad = missed

            setup.gate.requireClear(other, setOf(WATCH))
            setup.settle(1.seconds)
            setup.gate.requireClear(app, setOf(WATCH))
            setup.settle(if (missed) 45.seconds else 5.minutes)

            assertEquals(app, setup.watch.running, "loaded in $loadTime, missed: $missed")
            assertEquals(emptySet(), setup.watch.storage)
            if (loadTime == 10.seconds) assertEquals(listOf(app), setup.watch.launches)
        }
    }

    @Test
    fun aLoadingScreenThatMissesTheResetAppsLoadingIsFreed() {
        for (watchapp in listOf(false, true)) test { setup ->
            if (watchapp) {
                setup.install(lockerEntry(app).copy(type = "watchapp"))
                setup.watch.watchapps += app
                setup.watch.run(other)
            }
            setup.watch.run(app)
            setup.connect()
            setup.watch.loadTime = 1.seconds
            setup.watch.leaveTime = 2.seconds

            setup.gate.requireClear(app, setOf(WATCH))
            setup.settle()

            assertEquals(app, setup.watch.running, "the reset app is a watchapp: $watchapp")
        }
    }

    @Test
    fun aWatchfaceWhoseLoadingFailedAtTheEndOfAConnectionIsBackAfterTheNext() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.loadTime = 5.seconds
        setup.watch.failsALoad = true
        setup.watch.whenLaunched = setup::disconnect
        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()
        assertEquals(APP_FETCH, setup.watch.running)
        setup.watch.whenLaunched = {}

        setup.connect()

        assertEquals(app, setup.watch.running)
    }

    @Test
    fun anAppTheUserOpenedStaysThoughItLoadsLongOrItsStartIsNotReported() {
        for (watchapp in listOf(false, true)) for (reported in listOf(false, true)) test { setup ->
            val opened = Uuid.parse("2c3d4e5f-6a7b-4c8d-8e9f-1a2b3c4d5e6f")
            setup.install(lockerEntry(opened).copy(type = "watchapp"))
            setup.watch.watchapps += opened
            if (watchapp) {
                setup.install(lockerEntry(app).copy(type = "watchapp"))
                setup.watch.watchapps += app
            }
            setup.watch.run(app)
            setup.connect()
            if (reported) {
                setup.watch.loadTime = 25.seconds
                setup.watch.notLoaded += opened
            }
            setup.watch.whenClosed = {
                setup.watch.whenClosed = {}
                if (!reported) setup.watch.unreportedStarts = 1
                setup.watch.run(opened)
            }

            setup.gate.requireClear(app, setOf(WATCH))
            setup.settle()

            assertEquals(opened, setup.watch.running, "the reset app is a watchapp: $watchapp, start reported: $reported")
        }
    }

    @Test
    fun anAppTheUserOpensAfterLeavingTheLoadingScreenStays() {
        for (openedAfter in listOf(10.seconds, 12.seconds)) test { setup ->
            val opened = Uuid.parse("2c3d4e5f-6a7b-4c8d-8e9f-1a2b3c4d5e6f")
            setup.install(lockerEntry(opened).copy(type = "watchapp"))
            setup.watch.watchapps += opened
            setup.watch.run(app)
            setup.connect()
            setup.watch.loadTime = 5.seconds
            setup.watch.notLoaded += opened
            setup.watch.whenLaunched = {
                setup.watch.whenLaunched = {}
                backgroundScope.launch {
                    delay(2.seconds)
                    setup.watch.run(LAUNCHER)
                    delay(openedAfter)
                    setup.watch.run(opened)
                }
            }

            setup.gate.requireClear(app, setOf(WATCH))
            setup.settle()

            assertEquals(opened, setup.watch.running, "opened $openedAfter after leaving")
        }
    }

    @Test
    fun aRemovalTheWatchNeverGotIsTriedAgain() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.lostRemovals = 1

        setup.gate.requireClear(app, setOf(WATCH))

        assertEquals(setOf(other), storageWhenLetIn(setup))
        assertEquals(app, setup.watch.running)
        assertTrue(app in setup.watch.apps)
    }

    @Test
    fun aRemovalWhoseAnswerWasLostIsFinished() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.unansweredRemovals = 1

        setup.gate.requireClear(app, setOf(WATCH))

        assertEquals(setOf(other), storageWhenLetIn(setup))
        assertEquals(app, setup.watch.running)
        assertTrue(app in setup.watch.apps && app !in setup.watch.hidden)
    }

    @Test
    fun anAppWhoseEndTheWatchDidNotReportIsBackAfterTheNextTry() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.unreportedCloses = 1

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle(2.minutes)

        assertEquals(setOf(other), setup.watch.storage)
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
        assertTrue(app in setup.watch.apps && app !in setup.watch.hidden)
    }

    @Test
    fun aWatchThatReconnectsInTheLauncherGetsItsWatchfaceBack() = test { setup ->
        setup.watch.run(app)
        setup.connect()
        setup.watch.whenRemoved = setup::disconnect
        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle(5.seconds)
        assertEquals(LAUNCHER, setup.watch.running)
        setup.watch.whenRemoved = {}

        setup.connect()

        assertEquals(app, setup.watch.running)
        assertEquals(listOf(app), setup.watch.launches)
    }

    @Test
    fun theOrderIsSentAtOnceThoughTheWatchCannotRunAnotherApp() = test { setup ->
        val entry = lockerEntry(Uuid.random(), orderIndex = 2)
        setup.database.lockerEntryDao().insertOrReplaceAndOrder(
            listOf(entry.copy(platforms = entry.platforms.map { it.copy(name = "emery") })), syncLimit = 10,
        )
        setup.connect()

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle(5.seconds)

        assertEquals(setup.watch.apps.getValue(app), setup.watch.menu.first())
    }

    @Test
    fun aRestartRightAfterTheClearIsNotedLeavesTheOrderToTheNextConnection() = test { setup ->
        setup.connect()
        setup.gate.requireClear(app, setOf(WATCH))
        setup.store.whenSaved = setup::disconnect
        setup.settle()
        assertEquals(emptyMap(), setup.store.saved)
        setup.store.whenSaved = {}

        setup.gate = WatchappSessionGate(setup.store)
        setup.connect()

        assertEquals(listOf(app), setup.watch.removals)
        assertEquals(setup.watch.apps.getValue(app), setup.watch.menu.first())
    }

    @Test
    fun anAppThatLeavesTheSyncLimitBeforeItIsBackStaysOff() = test { setup ->
        setup.connect()
        setup.watch.whenRemoved = {
            setup.disconnect()
            backgroundScope.launch {
                setup.database.lockerEntryDao().insertOrReplaceAndOrder(
                    listOf(lockerEntry(other, orderIndex = 0), lockerEntry(app, orderIndex = 1)), syncLimit = 1,
                )
            }
        }
        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle()
        setup.watch.whenRemoved = {}

        setup.connect()

        assertEquals(setOf(other), setup.watch.apps.keys)
        assertEquals(app, setup.gate.allowedNow(app, WATCH))
    }

    @Test
    fun aRemovalDoesNotWaitForOtherCommands() = test { setup ->
        setup.connect()
        val pin = buildTimelinePin(other, Clock.System.now()) { layout = TimelineItem.Layout.GenericPin }
        setup.database.timelinePinDao().insertOrReplace(pin)
        setup.settle(1.seconds)
        assertEquals(setOf(pin.itemId), setup.watch.pins.keys)

        setup.gate.requireClear(app, setOf(WATCH))
        setup.settle(1.seconds)

        assertEquals(listOf(app), setup.watch.removals)
    }

    private companion object {
        const val SERIAL = "C000000000AB"
        val FIRMWARE = FirmwareVersion(
            stringVersion = "v4.48.4", timestamp = Instant.DISTANT_PAST, major = 4, minor = 48, patch = 4, suffix = null, gitHash = "",
            isRecovery = false, isDualSlot = false, isSlot0 = false,
        )
    }
}
