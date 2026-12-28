package com.anopticlabs.gravel.locker

import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.locker.Locker
import io.rebble.libpebblecommon.locker.LockerPBWCache
import kotlinx.io.Buffer
import kotlinx.io.files.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.uuid.Uuid

/** The app id read back from the names the PBW cache gives its files. */
class CachedPbwNameTest {
    private val cache = object : LockerPBWCache(AppContext()) {
        override suspend fun handleCacheMiss(appId: Uuid, version: String, locker: Locker): Path? = null
    }
    private val id = Uuid.random()

    @AfterTest
    fun cleanUp() = cache.deleteApp(id)

    @Test
    fun aCachedFilesNameGivesTheAppItIsStoredFor() {
        listOf("1.0", "", "1.0_beta").forEach { version ->
            cache.addPBWFileForApp(id, version, Buffer())
            assertEquals(id, LockerPBWCache.appIdOf(cache.cachedPbwPaths().single()), "version '$version'")
            cache.deleteApp(id)
        }
    }

    @Test
    fun aNameOfAnotherFormGivesNone() {
        assertNull(LockerPBWCache.appIdOf(Path("$id.pbw")))
        assertNull(LockerPBWCache.appIdOf(Path("app_1.0.pbw")))
    }
}
