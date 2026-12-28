package com.anopticlabs.gravel.locker

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import androidx.test.platform.app.InstrumentationRegistry
import com.anopticlabs.gravel.install.testPbw
import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.locker.Locker
import io.rebble.libpebblecommon.locker.LockerPBWCache
import io.rebble.pebblekit2.common.SendDataCallback
import io.rebble.pebblekit2.common.UniversalRequestResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.Buffer
import kotlinx.io.files.Path
import org.junit.After
import org.junit.Test
import org.koin.mp.KoinPlatform
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/**
 * A PebbleKit 2 timeline request for an installed app, through a bind to the running app's sender service. This process
 * calls as Gravel's own package, which the app's file names as its companion. The request deletes a pin that does not
 * exist, so an admitted one changes nothing. PebbleKit 2 must be on. The app is removed afterwards.
 *
 * Run with:
 * adb shell am instrument -w -r -e class \
 *   com.anopticlabs.gravel.locker.TimelinePinCompanionTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
class TimelinePinCompanionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val libPebble = KoinPlatform.getKoin().get<LibPebble>()
    // The running app's own cache is not in its public Koin graph; this one reads and writes the same directory.
    private val cache = object : LockerPBWCache(AppContext(context)) {
        override suspend fun handleCacheMiss(appId: Uuid, version: String, locker: Locker): Path? = null
    }
    private val id = Uuid.random()
    private val binder = CompletableDeferred<IBinder>()
    private var bindAsked = false
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            binder.complete(service)
        }
        override fun onServiceDisconnected(name: ComponentName) {}
    }

    @After
    fun cleanUp() = runBlocking<Unit> {
        if (bindAsked) context.unbindService(connection)
        libPebble.removeApp(id)
    }

    @Test
    fun aCompanionIsAdmittedOnlyWhileTheFileNamesTheInstalledApp() = runBlocking {
        assertTrue(libPebble.config.value.watchConfig.pebbleKit2Enabled, "PebbleKit 2 is off")
        assertTrue(libPebble.sideloadAppWithoutLaunch(testPbw(context, "$id"), id), "the app was not stored")
        bindSender()
        cacheFileNaming(id)
        assertEquals("UNKNOWN_PIN", deletePin())
        cacheFileNaming(Uuid.random())
        assertEquals("FAILED_NO_PERMISSIONS", deletePin())
    }

    /** Replaces the installed app's cached file with one that names the app [declared] and this package as a companion. */
    private fun cacheFileNaming(declared: Uuid) {
        val file = cache.cachedPbwPaths().single { LockerPBWCache.appIdOf(it) == id }
        val version = file.name.removePrefix("${id}_").removeSuffix(".pbw")
        val companions = """},"companionApp":{"android":{"apps":[{"package":"${context.packageName}"}]}}}"""
        val pbw = zipBytes(mapOf("appinfo.json" to appInfo(declared).replace("}}", companions).encodeToByteArray()))
        cache.addPBWFileForApp(id, version, Buffer().apply { write(pbw) })
    }

    private fun bindSender() {
        val sender = ComponentName(context, "io.rebble.libpebblecommon.pebblekit.two.PebbleSenderReceiver")
        bindAsked = true
        assertTrue(context.bindService(Intent().setComponent(sender), connection, Context.BIND_AUTO_CREATE), "no sender service")
    }

    private suspend fun deletePin(): String? {
        val reply = CompletableDeferred<Bundle>()
        val request = Bundle().apply {
            putString("ACTION", "DELETE_TIMELINE_PIN")
            putString("WATCHAPP_UUID", "$id")
            putString("TIMELINE_PIN_ID", "no such pin")
        }
        return withTimeout(10.seconds) {
            UniversalRequestResponse.Stub.asInterface(binder.await()).request(request, object : SendDataCallback.Stub() {
                override fun onResult(result: Bundle) {
                    reply.complete(result)
                }
            })
            reply.await().getBundle("TIMELINE_RESULT")?.getString("TYPE")
        }
    }
}
