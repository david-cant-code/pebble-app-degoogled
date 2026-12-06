package com.anopticlabs.gravel.logging

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import coredevices.coreapp.MainActivity
import coredevices.coreapp.ui.navigation.CoreDeepLinkHandler
import org.junit.Test
import org.koin.mp.KoinPlatform
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A Rebble sign-in link delivered to MainActivity is logged without its token on each path that logs it. */
class SignInLinkLogTest {
    private class Capture : LogWriter() {
        val lines = ConcurrentLinkedQueue<Pair<String, String>>()

        override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
            lines += tag to message + throwable?.stackTraceToString().orEmpty()
        }
    }

    @Test
    fun theLinkReachesTheLogWithoutItsToken() {
        val secret = "sign-in-link-test-${System.nanoTime()}"
        val link = "pebble://custom-boot-config-url/https%3A%2F%2Fboot.example%2Fapi%2Fstage2%2F%3Faccess_token%3D$secret%26t%3D1"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Started directly: MainActivity clears its intent once handled, which ActivityScenario cannot match (androidx.test
        // core 1.7.0, ActivityScenario.activityMatchesIntent).
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).setClass(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val loggers = setOf("MainActivity", "CoreDeepLinkHandler", "AppNavHost")
        fun logged() = capture.lines.filter { "custom-boot-config-url" in it.second }.map { it.first }.toSet()
        fun warned() = capture.lines.any { it.first == "AppNavHost" && it.second.startsWith("Failed to navigate to pebble://custom-boot-config-url") }
        val before = Logger.config.logWriterList
        var finished = false
        Logger.addLogWriter(capture)
        try {
            context.startActivity(intent)
            val deadline = System.currentTimeMillis() + 15_000
            while (!(logged().containsAll(loggers) && warned()) && System.currentTimeMillis() < deadline) Thread.sleep(100)
        } finally {
            Logger.setLogWriters(before)
            finished = finishActivities()
            KoinPlatform.getKoin().get<CoreDeepLinkHandler>().clearPendingDeepLink()
        }
        assertTrue(finished, "MainActivity did not finish")
        assertTrue(warned(), "the navigation warning for the link never came")
        assertEquals(loggers, logged().intersect(loggers), "a path that logs the link did not run")
        assertEquals(emptyList(), capture.lines.filter { secret in it.second })
    }

    private val capture = Capture()

    // Main thread only (androidx.test monitor 1.8.0, ActivityLifecycleMonitorImpl.getActivitiesInStage checks it).
    private fun liveActivities(): List<Activity> = Stage.entries.filter { it != Stage.DESTROYED }
        .flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) }

    private fun finishActivities(): Boolean {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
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
}
