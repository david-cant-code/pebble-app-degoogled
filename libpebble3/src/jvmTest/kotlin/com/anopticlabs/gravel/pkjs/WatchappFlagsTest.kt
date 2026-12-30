package com.anopticlabs.gravel.pkjs

import com.anopticlabs.gravel.locker.appInfo
import com.anopticlabs.gravel.locker.zipBytes
import com.anopticlabs.gravel.pkjs.WatchappFlag.HasWorker
import com.anopticlabs.gravel.pkjs.WatchappFlag.JavaScriptOnWatch
import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.locker.Locker
import io.rebble.libpebblecommon.locker.LockerPBWCache
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.files.Path
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

/** An app's flags, from its listing and from a file in the real PBW cache. */
class WatchappFlagsTest {
    private val cache = object : LockerPBWCache(AppContext()) {
        override suspend fun handleCacheMiss(appId: Uuid, version: String, locker: Locker): Path? = null
    }
    private val flags = StoredWatchappFlags(cache)
    private val app = Uuid.random()

    @AfterTest
    fun cleanUp() = cache.deleteApp(app)

    private suspend fun found(listing: Int) = WatchappFlag.entries.filter { flags.has(it, lockerEntry(app, flags = listing)) }

    /** Caches a file with one binary for the first Pebble, without a flag, and one for the Time 2 with [emery] as its flags. */
    private fun cacheFile(emery: Int, version: String = "1.0") {
        val manifest = """{"application":{"name":"app.bin","timestamp":0,"crc":0,"size":0},"resources":null,"debug":null,""" +
            """"generatedAt":0,"generatedBy":"","manifestVersion":2,"type":"application"}"""
        fun binary(flags: Int) = ByteBuffer.allocate(BINARY_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .put("PBLAPP".encodeToByteArray()).putInt(FLAGS_OFFSET, flags).array()
        val pbw = zipBytes(
            mapOf(
                "appinfo.json" to appInfo(app).encodeToByteArray(),
                "manifest.json" to manifest.encodeToByteArray(), "app.bin" to binary(0),
                "emery/manifest.json" to manifest.encodeToByteArray(), "emery/app.bin" to binary(emery),
            ),
        )
        cache.addPBWFileForApp(app, version, Buffer().apply { write(pbw) })
    }

    // The flags of two watchfaces for the Time 2, one of them written in JavaScript.
    @Test
    fun theListingIsEnough() = runTest {
        assertEquals(emptyList(), found(listing = 329))
        assertEquals(listOf(JavaScriptOnWatch), found(listing = 1353))
        assertEquals(listOf(HasWorker), found(listing = 0x10))
    }

    @Test
    fun eachPlatformOfTheListingCounts() = runTest {
        val entry = lockerEntry(app)
        val plain = entry.platforms.single()
        val listed = entry.copy(platforms = listOf(plain, plain.copy(name = "emery", processInfoFlags = 1353)))
        assertEquals(listOf(JavaScriptOnWatch), WatchappFlag.entries.filter { flags.has(it, listed) })
    }

    @Test
    fun theFileCountsWhenTheListingHasMadeUpFlags() = runTest {
        cacheFile(emery = 1353)
        assertEquals(listOf(JavaScriptOnWatch), found(listing = MADE_UP))
        cacheFile(emery = 0x10)
        assertEquals(listOf(HasWorker), found(listing = MADE_UP))
        cacheFile(emery = 329)
        assertEquals(emptyList(), found(listing = MADE_UP))
    }

    @Test
    fun aFileOfAnotherVersionOrOneThatCannotBeReadDoesNotCount() = runTest {
        cacheFile(emery = 1353, version = "2.0")
        assertEquals(emptyList(), found(listing = MADE_UP))
        cache.addPBWFileForApp(app, "1.0", Buffer().apply { write(zipBytes(mapOf("emery/manifest.json" to byteArrayOf(1)))) })
        assertEquals(emptyList(), found(listing = MADE_UP))
        assertEquals(listOf(JavaScriptOnWatch), found(listing = 1353))
    }

    private companion object {
        /** What StoreApplication.toLockerEntry stores for a watchface on the Time 2 listed without flags. */
        const val MADE_UP = 0x141
        const val BINARY_HEADER_SIZE = 120
        const val FLAGS_OFFSET = 96
    }
}
