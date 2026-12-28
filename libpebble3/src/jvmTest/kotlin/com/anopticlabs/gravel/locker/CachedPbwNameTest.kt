package com.anopticlabs.gravel.locker

import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.locker.Locker
import io.rebble.libpebblecommon.locker.LockerPBWCache
import kotlinx.io.Buffer
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.uuid.Uuid

/** The names the PBW cache gives its files: the app id read back from them, and the ones it does not look up. */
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
    fun aFileSetAsideIsFoundAgainOnlyOncePutBackAndIsDeletedWithItsApp() {
        cache.addPBWFileForApp(id, "1.0", Buffer())
        val file = assertNotNull(cache.cachedPbwFile(id, "1.0"))
        fun filesOfApp() = SystemFileSystem.list(assertNotNull(file.parent)).filter { it.name.startsWith("$id") }

        val setAside = cache.setAside(id)
        assertNull(cache.cachedPbwFile(id, "1.0"))
        assertEquals(emptyList(), cache.cachedPbwPaths().filter { it.name.startsWith("$id") })
        assertEquals(1, filesOfApp().size)

        cache.putBack(setAside)
        assertEquals(listOf(file), filesOfApp())

        cache.setAside(id)
        cache.deleteApp(id)
        assertEquals(emptyList(), filesOfApp())
    }

    @Test
    fun aNameOfAnotherFormGivesNone() {
        assertNull(LockerPBWCache.appIdOf(Path("$id.pbw")))
        assertNull(LockerPBWCache.appIdOf(Path("app_1.0.pbw")))
    }
}
