package com.anopticlabs.gravel.pkjs

import coredevices.pebble.firmware.testWatchInfo
import io.rebble.libpebblecommon.connection.CompanionApp
import io.rebble.libpebblecommon.connection.FakeConnectedDevice
import io.rebble.libpebblecommon.connection.PebbleDevice
import io.rebble.libpebblecommon.connection.fakeWatch
import io.rebble.libpebblecommon.database.entity.LockerEntry
import io.rebble.libpebblecommon.di.ConnectionCoroutineScope
import io.rebble.libpebblecommon.js.CompanionAppDevice
import io.rebble.libpebblecommon.js.PKJSApp
import io.rebble.libpebblecommon.metadata.WatchHardwarePlatform
import io.rebble.libpebblecommon.metadata.pbw.appinfo.PbwAppInfo
import io.rebble.libpebblecommon.metadata.pbw.appinfo.Resources
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.uuid.Uuid

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsPageSessionTest {
    private val watch = fakeWatch(connected = true) as FakeConnectedDevice
    private val otherWatch = fakeWatch(connected = true) as FakeConnectedDevice
    private val watches = MutableStateFlow<List<PebbleDevice>>(listOf(otherWatch, watch))
    private val appA = Uuid.parse("00000000-0000-0000-0000-00000000000a")
    private val sessionA = session(appA)
    private val sessionB = session(Uuid.parse("00000000-0000-0000-0000-00000000000b"))

    private fun session(app: Uuid) = PKJSApp(
        device = CompanionAppDevice(watch.identifier, testWatchInfo(WatchHardwarePlatform.CORE_ASTERIX, "v4.0.0"), watch),
        jsPath = Path("unused"),
        appInfo = PbwAppInfo(uuid = app.toString(), shortName = "Test", versionLabel = "1.0", resources = Resources()),
        lockerEntry = LockerEntry(app, "1.0", "Test", "watchapp", "Test", true, "1", platforms = emptyList()),
        connectionScope = ConnectionCoroutineScope(EmptyCoroutineContext),
    )

    private fun FakeConnectedDevice.runs(session: PKJSApp?) {
        (currentCompanionAppSessions as MutableStateFlow<List<CompanionApp>>).value = listOfNotNull(session)
    }

    private fun pageOf(app: Uuid?) = SettingsPageSession(watches, watch.identifier.asString, app)

    @Test
    fun theCurrentSessionIsKnownAtOnceAndOnlyForItsOwnApp() {
        assertNull(pageOf(appA).current, "no session")
        watch.runs(sessionB)
        assertNull(pageOf(appA).current, "another app's session")
        otherWatch.runs(sessionA)
        assertNull(pageOf(appA).current, "the app's session on another watch")
        watch.runs(sessionA)
        assertSame(sessionA, pageOf(appA).current)
        assertNull(pageOf(null).current, "a page without an app")
    }

    private fun TestScope.changesOf(app: Uuid) = mutableListOf<PKJSApp?>().also { seen ->
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { pageOf(app).changes.toList(seen) }
    }

    @Test
    fun theSessionIsGoneOnceAnotherAppRunsOnItsWatch() = runTest {
        watch.runs(sessionA)
        val seen = changesOf(appA)
        otherWatch.runs(sessionB)
        assertEquals(listOf<PKJSApp?>(sessionA), seen)
        watch.runs(sessionB)
        otherWatch.runs(sessionA)
        assertEquals(listOf(sessionA, null), seen)
    }

    @Test
    fun theSessionIsGoneWhileTheWatchIsNotConnected() = runTest {
        watch.runs(sessionA)
        val seen = changesOf(appA)
        watches.value = listOf(otherWatch)
        assertEquals(listOf(sessionA, null), seen)
        assertNull(pageOf(appA).current)
    }
}
