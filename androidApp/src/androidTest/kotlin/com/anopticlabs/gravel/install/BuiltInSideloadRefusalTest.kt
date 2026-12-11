package com.anopticlabs.gravel.install

import androidx.test.platform.app.InstrumentationRegistry
import io.rebble.libpebblecommon.SystemAppIDs
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.locker.LockerWrapper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.koin.mp.KoinPlatform
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/**
 * The running app's locker given app files that claim a built-in watch app's id, or whose binary names one. If a
 * refusal under test broke while a watch is connected, the file's entry could reach the watch; the one launch-path
 * call runs only after the same file was refused on the store-without-launch path. Stored control apps are removed.
 *
 * Run with:
 * adb shell am instrument -w -r -e class \
 *   com.anopticlabs.gravel.install.BuiltInSideloadRefusalTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
class BuiltInSideloadRefusalTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val libPebble = KoinPlatform.getKoin().get<LibPebble>()
    private val settings = SystemAppIDs.SETTINGS_APP_UUID

    // Only after a failure: restoring resets the order of every built-in.
    @After
    fun restoreTheBuiltInIfReplaced() = runBlocking {
        if (libPebble.getLockerApp(settings).first() !is LockerWrapper.SystemApp) libPebble.restoreSystemAppOrder()
    }

    @Test
    fun aFileClaimingABuiltInIsNotStored() = runBlocking<Unit> {
        assertIs<LockerWrapper.SystemApp>(libPebble.getLockerApp(settings).first())
        assertFalse(libPebble.sideloadAppWithoutLaunch(testPbw(context, settings.toString()), settings))
        assertIs<LockerWrapper.SystemApp>(libPebble.getLockerApp(settings).first())
    }

    // The call Dev Connection's sideload makes (DevConnectionTransport).
    @Test
    fun theOpenOnWatchPathRefusesItToo() = runBlocking<Unit> {
        val file = testPbw(context, settings.toString())
        assertFalse(libPebble.sideloadAppWithoutLaunch(file, settings))
        assertFalse(libPebble.sideloadApp(file))
        assertIs<LockerWrapper.SystemApp>(libPebble.getLockerApp(settings).first())
    }

    // The same file with a binary that names its own id is stored, so the refusal comes from the binary check.
    @Test
    fun aFileWhoseBinaryNamesABuiltInIsNotStored() = runBlocking<Unit> {
        val id = Uuid.random()
        val file = testPbwWithBinary(context, id, headerId = settings)
        val matching = testPbwWithBinary(context, id, headerId = id, name = "install-test-binary-matching")
        try {
            assertFalse(libPebble.sideloadAppWithoutLaunch(file, id))
            assertNull(libPebble.getLockerApp(id).first())
            assertTrue(libPebble.sideloadAppWithoutLaunch(matching, id))
            assertNotNull(libPebble.getLockerApp(id).first())
        } finally {
            libPebble.removeApp(id)
        }
    }

    @Test
    fun theSameFileWithAnotherIdIsStored() = runBlocking<Unit> {
        val id = Uuid.random()
        try {
            assertTrue(libPebble.sideloadAppWithoutLaunch(testPbw(context, id.toString()), id))
            assertNotNull(libPebble.cachedPbwSha256(id))
        } finally {
            libPebble.removeApp(id)
        }
    }
}
