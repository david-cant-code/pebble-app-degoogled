package com.anopticlabs.gravel.install

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.eygraber.uri.Uri
import coredevices.coreapp.MainActivity
import coredevices.coreapp.ui.navigation.CoreDeepLinkHandler
import coredevices.pebble.PebbleDeepLinkHandler
import io.rebble.libpebblecommon.connection.ConnectedPebble
import io.rebble.libpebblecommon.connection.LibPebble
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.koin.mp.KoinPlatform
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/**
 * Links to watch files reaching the running app: another app's content link to an app file sent to MainActivity starts
 * the install steps, language pack and firmware links reach their own steps, and links the handler does not read files
 * from open nothing. Nothing is installed: every step and firmware dialog is canceled.
 *
 * Run with:
 * adb shell am instrument -w -r -e class \
 *   com.anopticlabs.gravel.install.IncomingFileLinkTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
class IncomingFileLinkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val koin = KoinPlatform.getKoin()
    private val installer = koin.get<SideloadInstaller>()
    private val handler = koin.get<PebbleDeepLinkHandler>()
    private val downloads = mutableListOf<android.net.Uri>()
    private val copies = File(context.cacheDir, "incoming-files")

    // A file still being prepared shows its steps only later, so the steps are awaited before canceling.
    @After
    fun cleanUp() {
        await(timeoutMs = 3_000) { installer.pending.value }
        installer.cancel()
        handler.pendingFirmwareSideload.value?.let(handler::dismissPendingFirmwareSideload)
        downloads.forEach { context.contentResolver.delete(it, null, null) }
    }

    @Test
    fun anotherAppsLinkToAnAppFileStartsTheInstallSteps() {
        assumeTrue("Downloads in MediaStore needs Android 10", Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val link = insertDownload("pbw", testPbwBytes(Uuid.random().toString(), "Link Test"))
        var shown: PendingInstall? = null
        var finished = false
        try {
            // Started directly: MainActivity clears its intent once handled, which ActivityScenario cannot match
            // (androidx.test core 1.7.0, ActivityScenario.activityMatchesIntent).
            context.startActivity(
                Intent(Intent.ACTION_VIEW, link).setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            shown = await { installer.pending.value }
        } finally {
            installer.cancel()
            finished = finishActivities()
            koin.get<CoreDeepLinkHandler>().clearPendingDeepLink()
        }
        assertTrue(finished, "MainActivity did not finish")
        val app = assertIs<PendingApp>(shown)
        assertEquals("Link Test", app.title)
        assertEquals(AppInstallStep.Confirm, app.step)
    }

    @Test
    fun aLanguagePackLinkStartsItsStep() {
        assumeTrue("Downloads in MediaStore needs Android 10", Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        assumeTrue(
            "needs a connected watch that takes language packs",
            koin.get<LibPebble>().watches.value.any { it is ConnectedPebble.Language },
        )
        val link = insertDownload("pbl", byteArrayOf(1, 2, 3))
        assertTrue(handler.handle(Uri.parse(link.toString())))
        val pack = assertIs<PendingLanguagePack>(await { installer.pending.value })
        assertTrue(pack.shownName.endsWith("pbl"), pack.shownName)
    }

    @Test
    fun aNewerFirmwareFileReplacesTheWaitingOneAndOnlyTheShownOneCanBeConfirmed() {
        assumeTrue("Downloads in MediaStore needs Android 10", Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        assertTrue(handler.handle(Uri.parse(insertDownload("pbz", byteArrayOf(1, 2, 3)).toString())))
        val first = assertNotNull(await { handler.pendingFirmwareSideload.value })
        assertTrue(handler.handle(Uri.parse(insertDownload("pbz", byteArrayOf(4, 5)).toString())))
        val second = assertNotNull(await { handler.pendingFirmwareSideload.value?.takeIf { it != first } })
        assertNotEquals(first.file, second.file)
        assertFalse(File(first.file.toString()).exists(), "the replaced firmware file was kept")

        handler.confirmPendingFirmwareSideload(first)
        assertEquals(second, handler.pendingFirmwareSideload.value)
        handler.dismissPendingFirmwareSideload(second)
        assertNull(handler.pendingFirmwareSideload.value)
        assertFalse(File(second.file.toString()).exists())
    }

    @Test
    fun gravelsOwnProviderAndFileLinksOpenNoSteps() {
        val logs = File(context.cacheDir, "logs").apply { mkdirs() }
        val file = File(logs, "incoming-link-test.pbw").apply { writeBytes(testPbwBytes(Uuid.random().toString(), "Own File")) }
        val before = copies.list().orEmpty().toSet()
        try {
            val own = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file).toString()
            assertFalse(handler.handle(Uri.parse(own)))
            assertFalse(handler.handle(Uri.parse(android.net.Uri.fromFile(file).toString())))
            Thread.sleep(2_000)
            assertNull(installer.pending.value)
            assertEquals(before, copies.list().orEmpty().toSet(), "a refused link was copied")
        } finally {
            file.delete()
        }
    }

    private fun <T : Any> await(timeoutMs: Long = 15_000, read: () -> T?): T? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            read()?.let { return it }
            Thread.sleep(100)
        }
        return read()
    }

    private fun insertDownload(extension: String, bytes: ByteArray): android.net.Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "incoming-link-test-${System.nanoTime()}.$extension")
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        downloads += uri
        resolver.openOutputStream(uri)!!.use { it.write(bytes) }
        val stored = resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)!!.use {
            it.moveToFirst()
            it.getString(0)
        }
        assertTrue(stored.endsWith(".$extension"), "MediaStore renamed the test file to $stored")
        return uri
    }

    // Main thread only (androidx.test monitor 1.8.0, ActivityLifecycleMonitorImpl.getActivitiesInStage checks it).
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
}
