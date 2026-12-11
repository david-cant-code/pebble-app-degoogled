package com.anopticlabs.gravel.install

import androidx.test.platform.app.InstrumentationRegistry
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.Location
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.Network
import io.rebble.libpebblecommon.locker.PermissionSetting.Allow
import io.rebble.libpebblecommon.locker.PermissionSetting.Deny
import io.rebble.libpebblecommon.locker.PermissionSetting.FollowGlobal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.koin.mp.KoinPlatform
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.uuid.Uuid

/**
 * The running app storing a sideloaded app with the permissions its install steps chose. The app file holds no watch
 * binary, so nothing is sent to a watch; with a watch connected the call waits up to the locker's 40 s for a launch
 * that does not come. The app and its permissions are removed afterwards.
 *
 * Run with:
 * adb shell am instrument -w -r -e class \
 *   com.anopticlabs.gravel.install.SideloadPermissionsTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
class SideloadPermissionsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val libPebble = KoinPlatform.getKoin().get<LibPebble>()

    @Test
    fun theChosenPermissionsAreStoredAndUnnamedOnesAreKept() = runBlocking<Unit> {
        val id = Uuid.random()
        try {
            libPebble.setWatchappPermission(id, Location, Deny)
            // Its result says whether the app launched on every connected watch, which this file cannot.
            libPebble.sideloadAppWithPermissions(testPbw(context, id.toString()), mapOf(Network to Allow))
            assertNotNull(libPebble.cachedPbwSha256(id), "the app was not stored")
            assertEquals(Allow, libPebble.watchappPermissionSetting(id, Network).first())
            assertEquals(Deny, libPebble.watchappPermissionSetting(id, Location).first())
        } finally {
            libPebble.removeApp(id)
            libPebble.setWatchappPermission(id, Network, FollowGlobal)
            libPebble.setWatchappPermission(id, Location, FollowGlobal)
        }
    }
}
