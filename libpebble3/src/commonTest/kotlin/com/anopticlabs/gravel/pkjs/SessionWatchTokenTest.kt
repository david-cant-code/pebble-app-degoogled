package com.anopticlabs.gravel.pkjs

import io.rebble.libpebblecommon.LibPebbleConfig
import io.rebble.libpebblecommon.LibPebbleConfigFlow
import io.rebble.libpebblecommon.WatchConfigFlow
import io.rebble.libpebblecommon.connection.FakeLibPebble
import io.rebble.libpebblecommon.database.dao.FakeLockerAppPermissionDao
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.PermanentWatchId
import io.rebble.libpebblecommon.database.entity.LockerEntryAppstoreData
import io.rebble.libpebblecommon.js.CompanionAppDevice
import io.rebble.libpebblecommon.js.JsTokenUtil
import io.rebble.libpebblecommon.js.PKJSInterface
import io.rebble.libpebblecommon.js.fakeJsRunner
import io.rebble.libpebblecommon.locker.PermissionSetting
import io.rebble.libpebblecommon.locker.WatchappPermissionResolver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

/** The watch token a session's code gets from its bridge object, one bridge object per session. */
class SessionWatchTokenTest {
    private val app = Uuid.parse("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")
    private val config = MutableStateFlow(LibPebbleConfig())
    private val permissions = WatchappPermissionResolver(FakeLockerAppPermissionDao(), LibPebbleConfigFlow(config))

    private fun session(developer: String?): PKJSInterface {
        val store = developer?.let {
            LockerEntryAppstoreData(
                hearts = 0, developerId = it, timelineEnabled = false, removeLink = "", shareLink = "", pbwLink = "", userToken = null,
            )
        }
        val runner = fakeJsRunner(app, store)
        val watch = CompanionAppDevice(
            runner.device.identifier,
            runner.device.watchInfo.copy(serial = "Q402445E027E"),
            runner.device,
        )
        return object : PKJSInterface(runner, watch, FakeLibPebble(), JsTokenUtil(WatchConfigFlow(config), FakeWatchappIds(), permissions)) {
            override fun showToast(toast: String) = Unit
        }
    }

    // The expected values are JsTokenUtilWatchappIdsTest's.
    @Test
    fun aPermanentIdIsMadeFromTheStoreDeveloperOrTheSideloadedAppsUuid() = runTest {
        permissions.setWatchappPermission(app, PermanentWatchId, PermissionSetting.Allow)

        assertEquals("efd152dd01514dc5933dfc3bebe229a8", session("52b1c2d3e4f5a6b7c8d9e0f1").getWatchToken())
        assertEquals("c41e08507e63e9f4d709e464091c2dcc", session(developer = null).getWatchToken())
    }

    @Test
    fun aSessionKeepsItsIdWhenTheSwitchChanges() = runTest {
        val session = session(developer = null)
        assertEquals("watch:$app:Q402445E027E", session.getWatchToken())

        permissions.setWatchappPermission(app, PermanentWatchId, PermissionSetting.Allow)

        assertEquals("watch:$app:Q402445E027E", session.getWatchToken())
        assertEquals("c41e08507e63e9f4d709e464091c2dcc", session(developer = null).getWatchToken())
    }
}
