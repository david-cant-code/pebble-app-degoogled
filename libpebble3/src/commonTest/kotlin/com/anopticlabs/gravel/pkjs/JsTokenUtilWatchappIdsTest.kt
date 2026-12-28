package com.anopticlabs.gravel.pkjs

import io.rebble.libpebblecommon.LibPebbleConfig
import io.rebble.libpebblecommon.LibPebbleConfigFlow
import io.rebble.libpebblecommon.WatchConfig
import io.rebble.libpebblecommon.WatchConfigFlow
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.fakeWatch
import io.rebble.libpebblecommon.database.dao.FakeLockerAppPermissionDao
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.PermanentWatchId
import io.rebble.libpebblecommon.js.JsTokenUtil
import io.rebble.libpebblecommon.locker.PermissionSetting
import io.rebble.libpebblecommon.locker.WatchappPermissionResolver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.uuid.Uuid

class JsTokenUtilWatchappIdsTest {
    private val app = Uuid.parse("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")
    private val watchInfo = (fakeWatch(connected = true) as ConnectedPebbleDevice).watchInfo.copy(serial = "Q402445E027E")

    private val developer = "52b1c2d3e4f5a6b7c8d9e0f1"
    private val permissions = WatchappPermissionResolver(
        FakeLockerAppPermissionDao(),
        LibPebbleConfigFlow(MutableStateFlow(LibPebbleConfig())),
    )

    private fun util(emulateRemoteTimeline: Boolean = true) = JsTokenUtil(
        WatchConfigFlow(
            MutableStateFlow(LibPebbleConfig(watchConfig = WatchConfig(emulateRemoteTimeline = emulateRemoteTimeline))),
        ),
        FakeWatchappIds(),
        permissions,
    )

    @Test
    fun watchTokenIsTheAppsIdForThatWatch() = runTest {
        assertEquals("watch:$app:Q402445E027E", util().getWatchToken(app, developer, watchInfo))
        assertEquals("watch:$app:Q402445E027E", util().getWatchToken(app, null, watchInfo))
    }

    // Expected values: md5sum over the serial, the developer ID or uppercase app UUID, and upstream's salt.
    @Test
    fun withThePermanentWatchIdOnTheWatchTokenIsUpstreams() = runTest {
        permissions.setWatchappPermission(app, PermanentWatchId, PermissionSetting.Allow)

        assertEquals("efd152dd01514dc5933dfc3bebe229a8", util().getWatchToken(app, developer, watchInfo))
        assertEquals("c41e08507e63e9f4d709e464091c2dcc", util().getWatchToken(app, null, watchInfo))
    }

    @Test
    fun thePermanentWatchIdCoversOneAppAndOnlyItsWatchToken() = runTest {
        val other = Uuid.parse("1b2c3d4e-5f6a-4b7c-9d8e-0f1a2b3c4d5e")
        permissions.setWatchappPermission(app, PermanentWatchId, PermissionSetting.Allow)

        assertEquals("watch:$other:Q402445E027E", util().getWatchToken(other, developer, watchInfo))
        assertEquals("account:$app", util().getAccountToken(app))
        assertEquals("timeline:$app", util().getTimelineToken(app))
    }

    @Test
    fun turningThePermanentWatchIdOffGivesTheAppItsOwnIdAgain() = runTest {
        permissions.setWatchappPermission(app, PermanentWatchId, PermissionSetting.Allow)
        permissions.setWatchappPermission(app, PermanentWatchId, PermissionSetting.FollowGlobal)

        assertEquals("watch:$app:Q402445E027E", util().getWatchToken(app, developer, watchInfo))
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
