package com.anopticlabs.gravel.locker

import io.rebble.libpebblecommon.database.dao.FakeLockerAppPermissionDao
import io.rebble.libpebblecommon.database.dao.LockerAppPermissionDao
import io.rebble.libpebblecommon.database.entity.LockerAppPermission
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.Location
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.Network
import io.rebble.libpebblecommon.locker.PermissionSetting
import io.rebble.libpebblecommon.locker.storeWithPermissions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class StoreWithPermissionsTest {
    private val id = Uuid.random()

    @Test
    fun thePermissionsAreStoredBeforeTheStoreRuns() = runTest {
        val dao = FakeLockerAppPermissionDao()
        dao.insertOrReplace(LockerAppPermission(id, Location, granted = false))
        var seenInStore: Set<LockerAppPermission>? = null
        val result = dao.storeWithPermissions(id, mapOf(Network to PermissionSetting.Allow), undo = { error("no undo") }) {
            seenInStore = dao.getByAppUuid(id).toSet()
            "stored"
        }
        val expected = setOf(LockerAppPermission(id, Network, granted = true), LockerAppPermission(id, Location, granted = false))
        assertEquals("stored", result)
        assertEquals(expected, seenInStore)
        assertEquals(expected, dao.getByAppUuid(id).toSet())
    }

    @Test
    fun followGlobalRemovesTheRow() = runTest {
        val dao = FakeLockerAppPermissionDao()
        dao.insertOrReplace(LockerAppPermission(id, Network, granted = false))
        dao.storeWithPermissions(id, mapOf(Network to PermissionSetting.FollowGlobal), undo = {}) {}
        assertEquals(emptyList(), dao.getByAppUuid(id))
    }

    @Test
    fun aFailedStorePutsTheEarlierPermissionsBackAndRunsUndo() = runTest {
        val dao = FakeLockerAppPermissionDao()
        val earlier = setOf(LockerAppPermission(id, Network, granted = false), LockerAppPermission(id, Location, granted = true))
        earlier.forEach { dao.insertOrReplace(it) }
        var undone = false
        assertFailsWith<IllegalStateException> {
            dao.storeWithPermissions(
                id,
                mapOf(Network to PermissionSetting.Allow, Location to PermissionSetting.FollowGlobal),
                undo = { undone = true },
            ) { error("database full") }
        }
        assertTrue(undone)
        assertEquals(earlier, dao.getByAppUuid(id).toSet())
    }

    @Test
    fun aFailedStoreOfANewAppLeavesNoPermissions() = runTest {
        val dao = FakeLockerAppPermissionDao()
        var undone = false
        assertFailsWith<IllegalStateException> {
            dao.storeWithPermissions(id, mapOf(Network to PermissionSetting.Allow), undo = { undone = true }) { error("gone") }
        }
        assertTrue(undone)
        assertEquals(emptyList(), dao.getByAppUuid(id))
    }

    @Test
    fun aFailedPermissionWriteRestoresTheEarlierOnesAndLeavesTheStoreAlone() = runTest {
        val earlier = LockerAppPermission(id, Location, granted = true)
        val fake = FakeLockerAppPermissionDao().apply { insertOrReplace(earlier) }
        var writes = 0
        val dao = object : LockerAppPermissionDao by fake {
            override suspend fun insertOrReplace(permission: LockerAppPermission) {
                if (writes++ == 1) error("disk full")
                fake.insertOrReplace(permission)
            }
        }
        var stored = false
        var undone = false
        // The first write changes the earlier row; the second fails.
        val permissions = mapOf(Location to PermissionSetting.Deny, Network to PermissionSetting.Allow)
        assertFailsWith<IllegalStateException> {
            dao.storeWithPermissions(id, permissions, undo = { undone = true }) { stored = true }
        }
        assertFalse(stored)
        assertFalse(undone)
        assertEquals(listOf(earlier), fake.getByAppUuid(id))
    }

    @Test
    fun aStoreThatStartsWhileAnotherFailsKeepsItsOwnPermissions() = runTest {
        val dao = FakeLockerAppPermissionDao()
        val innerDone = CompletableDeferred<Unit>()
        lateinit var inner: Job
        assertFailsWith<IllegalStateException> {
            dao.storeWithPermissions(id, mapOf(Network to PermissionSetting.Allow), undo = {}) {
                inner = launch {
                    dao.storeWithPermissions(id, mapOf(Network to PermissionSetting.Deny), undo = {}) {}
                    innerDone.complete(Unit)
                }
                withTimeoutOrNull(1.seconds) { innerDone.await() }
                error("store failed")
            }
        }
        inner.join()
        assertEquals(listOf(LockerAppPermission(id, Network, granted = false)), dao.getByAppUuid(id))
    }

    @Test
    fun aFailedRestoreStillRunsUndoAndTheOriginalFailureIsThrown() = runTest {
        val dao = object : LockerAppPermissionDao by FakeLockerAppPermissionDao() {
            override suspend fun deleteByAppUuid(appUuid: Uuid) = error("database gone")
        }
        var undone = false
        val failure = assertFailsWith<IllegalStateException> {
            dao.storeWithPermissions(id, emptyMap(), undo = { undone = true }) { error("store failed") }
        }
        assertEquals("store failed", failure.message)
        assertTrue(undone)
        assertEquals("database gone", failure.suppressedExceptions.single().message)
    }
}
