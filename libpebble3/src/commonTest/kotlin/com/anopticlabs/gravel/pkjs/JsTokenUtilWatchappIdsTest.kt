package com.anopticlabs.gravel.pkjs

import io.rebble.libpebblecommon.LibPebbleConfig
import io.rebble.libpebblecommon.WatchConfig
import io.rebble.libpebblecommon.WatchConfigFlow
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.fakeWatch
import io.rebble.libpebblecommon.js.JsTokenUtil
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.uuid.Uuid

class JsTokenUtilWatchappIdsTest {
    private val app = Uuid.parse("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")
    private val watchInfo = (fakeWatch(connected = true) as ConnectedPebbleDevice).watchInfo.copy(serial = "Q402445E027E")

    private fun util(emulateRemoteTimeline: Boolean = true) = JsTokenUtil(
        WatchConfigFlow(
            MutableStateFlow(LibPebbleConfig(watchConfig = WatchConfig(emulateRemoteTimeline = emulateRemoteTimeline))),
        ),
        FakeWatchappIds(),
    )

    @Test
    fun watchTokenIsTheAppsIdForThatWatch() = runTest {
        assertEquals("watch:$app:Q402445E027E", util().getWatchToken(app, watchInfo))
    }

    @Test
    fun accountTokenIsTheAppsId() = runTest {
        assertEquals("account:$app", util().getAccountToken(app))
    }

    @Test
    fun timelineTokenIsTheAppsIdWhileTheTimelineIsEmulated() = runTest {
        assertEquals("timeline:$app", util().getTimelineToken(app))
    }

    @Test
    fun timelineTokenIsNullWhenTheTimelineIsNotEmulated() = runTest {
        assertNull(util(emulateRemoteTimeline = false).getTimelineToken(app))
    }
}
