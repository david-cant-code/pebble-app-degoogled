package com.anopticlabs.gravel.pkjs

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/** One install's IDs, in the directory its files are kept in, before and after an app is reset. */
class ResetWatchappIdsTest {
    private val filesDir: File = Files.createTempDirectory("reset-watchapp-ids-test").toFile()
    private val app = Uuid.parse("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")
    private val other = Uuid.parse("1b2c3d4e-5f6a-4b7c-9d8e-0f1a2b3c4d5e")

    @AfterTest
    fun cleanUp() {
        filesDir.deleteRecursively()
    }

    private fun WatchappIds.all(app: Uuid) = listOf(watchId(app, "Q402445E027E"), accountId(app), timelineId(app))

    @Test
    fun aResetChangesEachOfTheAppsIdsAndNoOtherApps() {
        val ids = installWatchappIds(filesDir)
        val before = ids.all(app)
        val others = ids.all(other)

        assertTrue(ids.renew(app))

        assertEquals(emptySet(), before.toSet() intersect ids.all(app).toSet())
        assertEquals(others, ids.all(other))
    }

    @Test
    fun aLaterProcessGivesTheIdsOfTheLastReset() {
        val ids = installWatchappIds(filesDir)
        ids.renew(app)
        val first = ids.all(app)
        ids.renew(app)
        val second = ids.all(app)

        assertNotEquals(first, second)
        assertEquals(second, installWatchappIds(filesDir).all(app))
        assertTrue(installWatchappIds(filesDir).lasting(app))
    }

    @Test
    fun aResetAppsIdsLastByItsOwnSecret() {
        // The shared secret's staged file has its name taken by a directory.
        assertTrue(File(filesDir, "watchapp_id_secret.new").mkdir())
        val ids = installWatchappIds(filesDir)
        assertFalse(ids.lasting(app))

        assertTrue(ids.renew(app))

        assertTrue(ids.lasting(app))
        assertFalse(ids.lasting(other))
    }

    @Test
    fun aResetThatCannotBeStoredKeepsTheIds() {
        val ids = installWatchappIds(filesDir)
        val before = ids.all(app)
        // The staged file's name is taken by a directory.
        assertTrue(File(filesDir, "watchapp_id_secret-$app.new").mkdir())

        assertFalse(ids.renew(app))

        assertEquals(before, ids.all(app))
        assertTrue(ids.lasting(app))
        assertEquals(before, installWatchappIds(filesDir).all(app))
    }

    @Test
    fun aResetWhoseSaveIsNotSureGivesTheIdsALaterProcessGives() {
        for (earlierReset in listOf(false, true)) {
            val dir = File(filesDir, "$earlierReset").apply { mkdir() }
            val ids = installWatchappIds(dir)
            if (earlierReset) assertTrue(ids.renew(app))
            ids.all(app)

            // The file is written and moved into place, and the sync of its directory throws.
            Thread.currentThread().interrupt()
            assertFalse(ids.renew(app))
            assertTrue(Thread.interrupted())

            assertEquals(installWatchappIds(dir).all(app), ids.all(app))
        }
    }

    @Test
    fun aSecretThatCannotBeReadGivesTheSameIdsUntilTheProcessEnds() {
        assertTrue(File(filesDir, "watchapp_id_secret-$app").mkdir())
        val ids = installWatchappIds(filesDir)

        assertEquals(ids.all(app), ids.all(app))
        assertFalse(ids.lasting(app))
    }

    @Test
    fun withoutItsOwnSecretAResetAppHasTheIdsFromBefore() {
        val before = installWatchappIds(filesDir).all(app)
        installWatchappIds(filesDir).renew(app)

        assertTrue(File(filesDir, "watchapp_id_secret-$app").delete())

        assertEquals(before, installWatchappIds(filesDir).all(app))
    }
}
