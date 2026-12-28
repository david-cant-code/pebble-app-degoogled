package coredevices.coreapp.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.test.platform.app.InstrumentationRegistry
import io.rebble.libpebblecommon.LibPebbleConfig
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.PebbleIdentifier
import io.rebble.libpebblecommon.di.ConnectionCoroutineScope
import io.rebble.libpebblecommon.di.LibPebbleCoroutineScope
import io.rebble.libpebblecommon.js.CompanionAppDevice
import io.rebble.libpebblecommon.metadata.pbw.appinfo.AndroidCompanionAppInstance
import io.rebble.libpebblecommon.metadata.pbw.appinfo.AndroidCompanionAppRoot
import io.rebble.libpebblecommon.metadata.pbw.appinfo.CompanionApp
import io.rebble.libpebblecommon.metadata.pbw.appinfo.PbwAppInfo
import io.rebble.libpebblecommon.metadata.pbw.appinfo.Resources
import io.rebble.libpebblecommon.pebblekit.two.PebbleKit2
import io.rebble.libpebblecommon.pebblekit.two.PebbleKitWatchIdentity
import io.rebble.libpebblecommon.services.appmessage.AppMessageData
import io.rebble.libpebblecommon.services.appmessage.AppMessageResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.koin.core.context.GlobalContext
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.uuid.Uuid

/**
 * Drives a real PebbleKit 2 session against a listener service the test APK exports, so the
 * session's outbound binding is observed from the companion's side. Pins the toggle at the
 * session: a session started while PebbleKit 2 is off binds out to nothing, at start and at
 * stop, and one started while it is on sends the companion APP_OPENED and, on stop,
 * APP_CLOSED. Pins too which watch identifier the companion gets. The session reads the toggle
 * from the app's config, so the test flips the real config and restores it.
 *
 * Run with:
 * adb shell am instrument -w -e class \
 *   coredevices.coreapp.util.PebbleKit2SessionTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
class PebbleKit2SessionTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val libPebble: LibPebble = GlobalContext.get().get()
    private lateinit var original: LibPebbleConfig
    private var connectionScope: ConnectionCoroutineScope? = null
    private var libPebbleScope: LibPebbleCoroutineScope? = null

    private data class Call(val action: String, val watchId: String?)

    /** The calls the listener service reported, in order; it runs in another process. */
    private val calls = LinkedBlockingQueue<Call>()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.getStringExtra(RecordingPebbleKit2ListenerService.EXTRA_ACTION) ?: return
            calls.put(Call(action, intent.getStringExtra(RecordingPebbleKit2ListenerService.EXTRA_WATCH_ID)))
        }
    }

    @Before
    fun snapshot() {
        original = libPebble.config.value
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(RecordingPebbleKit2ListenerService.ACTION_RECORDED),
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    @After
    fun restore() {
        context.unregisterReceiver(receiver)
        connectionScope?.cancel()
        libPebbleScope?.cancel()
        libPebble.updateConfig(original)
    }

    @Test
    fun bindsOutToTheCompanionWhilePebbleKit2IsOn() {
        setPebbleKit2(true)
        val session = startSession()
        assertEquals("APP_OPENED", nextCall()?.action)

        runBlocking { session.stop() }
        assertEquals("APP_CLOSED", nextCall()?.action)
    }

    @Test
    fun everyCallCarriesTheIdentifierMadeForTheCompanion() {
        setPebbleKit2(true)
        val ownId = assertNotNull(
            PebbleKitWatchIdentity().pseudonymFor(instrumentation.context.packageName, testWatchInfo().serial),
        )

        val session = startSession(flowOf(message))
        assertEquals(Call("APP_OPENED", ownId), nextCall())
        assertEquals(Call("ACTION_RECEIVE_DATA_FROM_WATCH", ownId), nextCall())

        runBlocking { session.stop() }
        assertEquals(Call("APP_CLOSED", ownId), nextCall())
    }

    @Test
    fun aMessageIsRefusedWhileNoCompanionIsInstalled() {
        setPebbleKit2(true)
        val session = startSession(flowOf(message), companions = listOf(ABSENT_COMPANION))
        assertIs<AppMessageResult.NACK>(watch.results.poll(10, TimeUnit.SECONDS))

        runBlocking { session.stop() }
        assertNull(calls.poll(3, TimeUnit.SECONDS))
    }

    @Test
    fun bindsOutToNothingWhilePebbleKit2IsOff() {
        setPebbleKit2(false)
        val session = startSession()
        assertNull(
            calls.poll(3, TimeUnit.SECONDS),
            "the session reached the companion while PebbleKit 2 is off",
        )

        runBlocking { session.stop() }
        assertNull(
            calls.poll(3, TimeUnit.SECONDS),
            "stopping the session reached the companion while PebbleKit 2 is off",
        )
    }

    private val message = AppMessageData(1u, Uuid.parse(APP_UUID), mapOf(0 to "hello"))
    private val watch = RecordingWatch()

    private fun nextCall(): Call? = calls.poll(10, TimeUnit.SECONDS)

    private fun setPebbleKit2(enabled: Boolean) {
        val config = libPebble.config.value
        libPebble.updateConfig(config.copy(watchConfig = config.watchConfig.copy(pebbleKit2Enabled = enabled)))
    }

    private fun startSession(
        messages: Flow<AppMessageData> = emptyFlow(),
        companions: List<String> = listOf(ABSENT_COMPANION, instrumentation.context.packageName),
    ): PebbleKit2 {
        val device = CompanionAppDevice(
            identifier = object : PebbleIdentifier {
                override val asString = "test-watch"
            },
            watchInfo = testWatchInfo(),
            appMessages = watch,
        )
        val connection = ConnectionCoroutineScope(SupervisorJob() + Dispatchers.Default)
        val lib = LibPebbleCoroutineScope(SupervisorJob() + Dispatchers.Default)
        connectionScope = connection
        libPebbleScope = lib
        val session = PebbleKit2(device, appInfo(companions), pkjsRunning = false, lib, connection)
        runBlocking { session.start(messages) }
        return session
    }

    private fun appInfo(companions: List<String>) = PbwAppInfo(
        uuid = APP_UUID,
        shortName = "test",
        versionLabel = "1.0",
        resources = Resources(),
        companionApp = CompanionApp(
            android = AndroidCompanionAppRoot(
                apps = companions.map { AndroidCompanionAppInstance(pkg = it) },
            ),
        ),
    )

    private companion object {
        const val APP_UUID = "864369ab-1f37-4a2e-9243-dd6b21af9c14"
        const val ABSENT_COMPANION = "com.example.not.installed"
    }
}
