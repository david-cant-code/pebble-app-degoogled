package com.anopticlabs.gravel.rebble

import android.Manifest
import android.app.NotificationManager
import android.graphics.Bitmap
import android.service.notification.StatusBarNotification
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.request.Options
import coil3.toUri
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.anopticlabs.gravel.locker.PbwDownloadGate
import coredevices.database.AppstoreSourceDao
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.koin.mp.KoinPlatform
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.uuid.Uuid

/**
 * The running app's download gate and image loader with the built-in Rebble App Store off, which the host tests and the
 * source sentinel see only in parts. Turns the store off for the test and back to how it was after, and closes the
 * notices the phone owes for good: each app it closes is marked noticed, so its popup and notification do not come back.
 */
class RebbleStoreGraphTest {
    @get:Rule
    val postNotifications: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val koin = KoinPlatform.getKoin()
    private val sources = koin.get<AppstoreSourceDao>()
    private val notice = koin.get<RebbleDownloadNotice>()
    private val builtIn = runBlocking { sources.getAllSources().first().single { it.isBuiltInRebbleStore() } }

    private suspend fun closeTheOwedNotice() {
        while (true) notice.dismiss((notice.owedApp.value ?: return).id)
    }

    @Before
    fun turnTheStoreOff() = runBlocking {
        sources.setSourceEnabled(builtIn.id, false)
        closeTheOwedNotice()
    }

    @After
    fun putTheStoreBack() = runBlocking {
        closeTheOwedNotice()
        sources.setSourceEnabled(builtIn.id, builtIn.enabled)
    }

    @Test
    fun aRefusedDownloadOwesTheNoticeAndPostsItsNotification() = runBlocking<Unit> {
        val gate = koin.get<PbwDownloadGate>()
        assertIs<RebbleStoreDownloadGate>(gate)
        val link = "https://storage.googleapis.com/rebble-pbws/pbw/graph-test.pbw"
        val app = Uuid.random()
        assertFalse(gate.mayDownload(link, app, "Graph Test App"))
        assertEquals(RefusedApp(app, "Graph Test App"), notice.owedApp.value)
        assertNotNull(awaitNotification(rebbleDownloadNoticeTitle("Graph Test App")), "no notification was posted")
    }

    @Test
    fun theImageLoaderRefusesRebblesPicturesWhileTheStoreIsOff() = runBlocking<Unit> {
        val request = ImageRequest.Builder(context).data("https://assets2.rebble.io/exact/144x168/graph-test").build()
        val result = SingletonImageLoader.get(context).execute(request)
        assertIs<ErrorResult>(result)
        assertIs<RebbleStoreOffException>(result.throwable)
    }

    // The loader's first network fetcher, called without the interceptor in front of it, so only the hop check on its own
    // client can refuse.
    @Test
    fun theImageLoadersNetworkFetcherRefusesRebblesPicturesWhileTheStoreIsOff() = runBlocking<Unit> {
        val loader = SingletonImageLoader.get(context)
        val picture = "https://assets2.rebble.io/exact/144x168/graph-test".toUri()
        val fetcher = assertNotNull(loader.components.newFetcher(picture, Options(context), loader)).first
        assertFailsWith<RebbleStoreOffException> { fetcher.fetch() }
    }

    // A memory-cache hit skips the fetcher and its client's hop check (coil-core 3.5.0, EngineInterceptor.intercept), so
    // only the interceptor can refuse it. The control shows that the loader finds a seeded entry.
    @Test
    fun theImageLoaderRefusesRebblesCachedPicturesWhileTheStoreIsOff() = runBlocking<Unit> {
        val loader = SingletonImageLoader.get(context)
        val cache = assertNotNull(loader.memoryCache)
        val keys = listOf("graph-test-cached-control", "graph-test-cached-rebble")
        fun seeded(url: String, key: String): ImageRequest {
            cache[MemoryCache.Key(key)] = MemoryCache.Value(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).asImage())
            return ImageRequest.Builder(context).data(url).memoryCacheKey(key).build()
        }
        try {
            val control = loader.execute(seeded("https://example.invalid/graph-test", keys[0]))
            assertIs<SuccessResult>(control)
            assertEquals(DataSource.MEMORY_CACHE, control.dataSource)

            val result = loader.execute(seeded("https://assets2.rebble.io/exact/144x168/graph-test-cached", keys[1]))
            assertIs<ErrorResult>(result)
            assertIs<RebbleStoreOffException>(result.throwable)
        } finally {
            keys.forEach { cache.remove(MemoryCache.Key(it)) }
        }
    }

    private fun awaitNotification(title: String): StatusBarNotification? {
        val manager = context.getSystemService(NotificationManager::class.java)
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            manager.activeNotifications.firstOrNull { it.notification.extras.getCharSequence("android.title") == title }
                ?.let { return it }
            Thread.sleep(100)
        }
        return null
    }
}
