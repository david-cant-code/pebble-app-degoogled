package com.anopticlabs.gravel.links

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.core.util.Consumer
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import CommonRoutes
import coredevices.coreapp.MainActivity
import coredevices.coreapp.ui.navigation.CoreDeepLinkHandler
import coredevices.util.CommonBuildKonfig
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.koin.mp.KoinPlatform
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * MainActivity keeps no intent once onCreate or onNewIntent returns, and deep-link ids another app puts on a launching
 * intent do not navigate; a link whose host is oauth goes to the ordinary link handlers; a link reopened from Recents is
 * not handed to the link handlers again. Needs a phone past setup with Gravel's screen closed.
 */
class IncomingLinkClearTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val application = context.applicationContext as Application

    // Each MainActivity created, and whether its intent was gone when its onCreate returned.
    private val created = ConcurrentLinkedQueue<Pair<Activity, Boolean>>()
    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) {
            if (activity is MainActivity) created += activity to (activity.intent == null)
        }
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    private class Capture : LogWriter() {
        val lines = ConcurrentLinkedQueue<Pair<String, String>>()

        override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
            lines += tag to message
        }
    }

    private val capture = Capture()
    private val writers = Logger.config.logWriterList

    @Before
    fun watch() {
        // onActivityPostCreated first appears in android10-release (Application.ActivityLifecycleCallbacks).
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        application.registerActivityLifecycleCallbacks(lifecycle)
        Logger.addLogWriter(capture)
    }

    @After
    fun stopWatching() {
        Logger.setLogWriters(writers)
        application.unregisterActivityLifecycleCallbacks(lifecycle)
        val finished = finishActivities()
        KoinPlatform.getKoin().get<CoreDeepLinkHandler>().clearPendingDeepLink()
        assertTrue(finished, "MainActivity did not finish")
    }

    @Test
    fun deepLinkExtrasOnALaunchingIntentDoNotNavigate() {
        // The bug report list, the extras' target, is registered only in QA builds (AppNavHost).
        assertTrue(CommonBuildKonfig.QA, "this build has no bug report routes to aim the extras at")
        val oauth = Uri.parse("pebble://oauth/clear-test")
        val intents = listOf(
            Intent(Intent.ACTION_VIEW, oauth),
            Intent(Intent.ACTION_VIEW, oauth).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK),
            Intent(Intent.ACTION_VIEW, Uri.parse("pebble://clear-test")),
            Intent(Intent.ACTION_MAIN),
        )
        for (intent in intents) {
            created.clear()
            capture.lines.clear()
            start(intent.withNavigationExtras())
            awaitFirstDestination()
            val routes = capture.lines.map { it.second }.filter { it.startsWith(DESTINATION_LOG) }
            assertTrue(routes.none { BUG_REPORTS_ROUTE in it }, "$intent navigated: $routes")
            assertEquals(listOf(true), created.map { it.second }, "$intent: one MainActivity, its intent gone after onCreate")
            assertFalse(created.single().first.isFinishing, "$intent: the navigation library restarted the task")
            if (intent.data == oauth) {
                assertTrue(capture.lines.any { it.first == "CoreDeepLinkHandler" && "pebble://oauth" in it.second }, "$intent")
                assertTrue(capture.lines.none { it.first == "OAuthRedirectHandler" }, "$intent went to OAuthRedirectHandler")
            }
            assertTrue(finishActivities(), "MainActivity did not finish")
        }
    }

    @Test
    fun aNewIntentIsGoneOnceHandled() {
        start(Intent(Intent.ACTION_MAIN))
        awaitFirstDestination()
        val activity = created.single().first as MainActivity
        val delivered = CountDownLatch(1)
        val listener = Consumer<Intent> { delivered.countDown() }
        // A marker only onNewIntent's own clearing can remove: onCreate already left the activity without an intent.
        instrumentation.runOnMainSync {
            activity.intent = Intent("com.anopticlabs.gravel.test.MARKER")
            activity.addOnNewIntentListener(listener)
        }
        start(Intent(Intent.ACTION_VIEW, Uri.parse("pebble://oauth/clear-test")).withNavigationExtras())
        assertTrue(delivered.await(15, TimeUnit.SECONDS), "the second intent never arrived")
        var left: Intent? = Intent()
        // Runs after the main-thread message that called onNewIntent.
        instrumentation.runOnMainSync {
            activity.removeOnNewIntentListener(listener)
            left = activity.intent
        }
        assertNull(left)
    }

    @Test
    fun aRecreatedActivityHoldsNoIntent() {
        start(Intent(Intent.ACTION_VIEW, Uri.parse("pebble://clear-test")))
        awaitFirstDestination()
        val first = created.single().first
        created.clear()
        instrumentation.runOnMainSync { first.recreate() }
        val deadline = System.currentTimeMillis() + 15_000
        while (created.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(100)
        assertEquals(listOf(true), created.map { it.second })
    }

    @Test
    fun aLinkReopenedFromRecentsIsNotHandled() {
        val host = "recents-test-${System.nanoTime()}"
        val link = Uri.parse("pebble://$host")
        fun handled() = capture.lines.any { it.first == "CoreDeepLinkHandler" && host in it.second }

        start(Intent(Intent.ACTION_VIEW, link).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        assertTrue(awaitLine { it == "MainActivity" to "handleIntent: not handling a link reopened from Recents" }, "no refusal")
        assertFalse(handled(), "a link reopened from Recents reached the link handlers")
        assertTrue(finishActivities(), "MainActivity did not finish")

        start(Intent(Intent.ACTION_VIEW, link))
        assertTrue(awaitLine { it.first == "CoreDeepLinkHandler" && host in it.second }, "the same link without the flag was not handled")
    }

    // Started directly, for the reason SignInLinkLogTest gives.
    private fun start(intent: Intent) {
        context.startActivity(intent.setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // Waits for the first screen the nav host shows, from App's destination log.
    private fun awaitFirstDestination() =
        assertTrue(awaitLine { it.second.startsWith(DESTINATION_LOG) }, "the nav host showed no screen")

    private fun awaitLine(matches: (Pair<String, String>) -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            if (capture.lines.any(matches)) return true
            Thread.sleep(50)
        }
        return false
    }

    // Main thread only, as in SignInLinkLogTest.
    private fun liveActivities(): List<Activity> = Stage.entries.filter { it != Stage.DESTROYED }
        .flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) }

    private fun finishActivities(): Boolean {
        instrumentation.runOnMainSync { liveActivities().forEach { it.finish() } }
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            var left = 0
            instrumentation.runOnMainSync { left = liveActivities().size }
            if (left == 0) return true
            Thread.sleep(100)
        }
        return false
    }

    private companion object {
        const val DESTINATION_LOG = "Nav: Destination Changed to route="
        const val BUG_REPORTS_ROUTE = "ViewMyBugReportsRoute"

        // The navigation library's deep-link extra (navigation-runtime 2.9.7, NavController.KEY_DEEP_LINK_IDS): the nav
        // graph's id, 0 because AppNavHost names no graph route, then the bug report list's (navigation-common 2.9.7,
        // NavDestinationBuilder and generateHashCode: an object route's id is its serial name's hash).
        fun Intent.withNavigationExtras(): Intent = putExtra(
            "android-support-nav:controller:deepLinkIds",
            intArrayOf(0, CommonRoutes.ViewMyBugReportsRoute.serializer().descriptor.serialName.hashCode()),
        )
    }
}
