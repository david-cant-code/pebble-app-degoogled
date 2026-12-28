package com.anopticlabs.gravel.locker

import androidx.room.execSQL
import androidx.room.useWriterConnection
import androidx.test.platform.app.InstrumentationRegistry
import com.anopticlabs.gravel.install.testPbw
import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.database.entity.LockerAppPermission
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import io.rebble.libpebblecommon.locker.Locker
import io.rebble.libpebblecommon.locker.LockerPBWCache
import io.rebble.libpebblecommon.web.LockerEntry
import io.rebble.libpebblecommon.web.LockerEntryCompanions
import io.rebble.libpebblecommon.web.LockerEntryCompatibility
import io.rebble.libpebblecommon.web.LockerEntryCompatibilityPhonePlatformDetails
import io.rebble.libpebblecommon.web.LockerEntryCompatibilityWatchPlatformDetails
import io.rebble.libpebblecommon.web.LockerEntryDeveloper
import io.rebble.libpebblecommon.web.LockerEntryFirmwareVersion
import io.rebble.libpebblecommon.web.LockerEntryLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import org.junit.After
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/**
 * A store listing added over an installed app, through a real Locker over an in-memory database. The sideloaded app's
 * file sits in the app's own PBW cache under a random id and is removed after.
 *
 * Run with:
 * adb shell am instrument -w -r -e class \
 *   com.anopticlabs.gravel.locker.StoreListingAccessTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
class StoreListingAccessTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = testDatabase(context)
    private val permissions = database.lockerAppPermissionDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cache = object : LockerPBWCache(AppContext(context)) {
        override suspend fun handleCacheMiss(appId: Uuid, version: String, locker: Locker): Path? = null
    }
    private val cachedIds = mutableListOf<Uuid>()
    private val locker = testLocker(context, database, cache, scope)
    private val phone = LockerEntryCompatibilityPhonePlatformDetails(supported = true)
    private val watch = LockerEntryCompatibilityWatchPlatformDetails(supported = true, firmware = LockerEntryFirmwareVersion(major = 4))

    @After
    fun cleanUp() {
        cachedIds.forEach { cache.deleteApp(it) }
        scope.cancel()
        database.close()
    }

    @Test
    fun aListingFromTheSameDeveloperResetsTheAccessOfTheAppItReplacesOnly() = runBlocking {
        val replaced = Uuid.random()
        val other = Uuid.random()
        listOf(replaced, other).forEach { id ->
            locker.addAppToLocker(listing(id, version = "1.0"))
            LockerAppPermissionType.entries.forEach { permissions.insertOrReplace(LockerAppPermission(id, it, granted = true)) }
        }

        locker.addAppToLocker(listing(replaced, version = "2.0"))

        assertEquals("2.0", locker.getApp(replaced)?.version)
        assertEquals(emptyList(), permissions.getByAppUuid(replaced))
        assertEquals(LockerAppPermissionType.entries.toSet(), permissions.getByAppUuid(other).map { it.permission }.toSet())
    }

    /** The version and the cached file of an app sideloaded under [id]. */
    private suspend fun sideload(id: Uuid): Pair<String, Path> {
        cachedIds += id
        assertTrue(locker.sideloadAppWithoutLaunch(testPbw(context, "$id"), id), "the app was not stored")
        val version = assertNotNull(locker.getApp(id)).version
        return version to assertNotNull(cache.cachedPbwFile(id, version))
    }

    @Test
    fun aRequestForAnotherVersionLeavesTheInstalledAppsFile() = runBlocking {
        val id = Uuid.random()
        val (version, file) = sideload(id)
        assertFails { cache.getPBWFileForApp(id, "$version-earlier", locker) }
        assertEquals(file, cache.cachedPbwFile(id, version))
    }

    @Test
    fun aListingWithTheSameVersionReplacesASideloadedAppWithItsFileAndAccess() = runBlocking {
        val id = Uuid.random()
        val (version, file) = sideload(id)
        val folder = assertNotNull(file.parent)
        permissions.insertOrReplace(LockerAppPermission(id, LockerAppPermissionType.Network, granted = true))

        locker.addAppToLocker(listing(id, version))

        assertEquals(false, locker.getApp(id)?.sideloaded)
        assertNull(cache.cachedPbwFile(id, version))
        assertEquals(emptyList(), SystemFileSystem.list(folder).filter { it.name.startsWith("$id") })
        assertEquals(emptyList(), permissions.getByAppUuid(id))
    }

    @Test
    fun aListingThatCannotBeStoredLeavesTheInstalledAppItsFileAndAccess() = runBlocking {
        val id = Uuid.random()
        val (version, file) = sideload(id)
        permissions.insertOrReplace(LockerAppPermission(id, LockerAppPermissionType.Network, granted = true))
        database.useWriterConnection {
            it.execSQL("CREATE TRIGGER refuse BEFORE INSERT ON LockerEntryEntity BEGIN SELECT RAISE(ABORT, 'refused'); END")
        }

        assertFails { locker.addAppToLocker(listing(id, version)) }

        assertEquals(true, locker.getApp(id)?.sideloaded)
        assertEquals(file, cache.cachedPbwFile(id, version))
        assertEquals(listOf(LockerAppPermissionType.Network), permissions.getByAppUuid(id).map { it.permission })
    }

    private fun listing(id: Uuid, version: String) = LockerEntry(
        id = "listing",
        uuid = "$id",
        title = "A",
        type = "watchface",
        category = "Faces",
        version = version,
        hearts = 0,
        isConfigurable = false,
        isTimelineEnabled = false,
        links = LockerEntryLinks(remove = "", href = "", share = ""),
        developer = LockerEntryDeveloper(id = "developer", name = "D", contactEmail = ""),
        hardwarePlatforms = emptyList(),
        compatibility = LockerEntryCompatibility(
            ios = phone, android = phone, aplite = watch, basalt = watch, chalk = watch, diorite = watch, emery = watch,
        ),
        companions = LockerEntryCompanions(android = null, ios = null),
    )
}
