package com.anopticlabs.gravel.pkjs

import androidx.test.filters.SmallTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/** [installWatchappIds] on a phone, in this test package's own storage. */
@SmallTest
class InstallWatchappIdsDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().context
    private val secretFile = File(context.filesDir, WATCHAPP_ID_SECRET_FILE)
    private val app = Uuid.parse("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")

    @After
    fun cleanUp() {
        secretFile.delete()
    }

    @Test
    fun keepsItsSecretInTheFilesDirectory() {
        secretFile.delete()

        val id = installWatchappIds(context).accountId(app)

        assertTrue(id.matches(Regex("[0-9a-f]{32}")), "not 32 lowercase hex: $id")
        assertEquals(32L, secretFile.length())
        assertEquals(id, HmacWatchappIds { secretFile.readBytes() }.accountId(app))
    }

    @Test
    fun aNewInstanceGivesTheSameIds() {
        assertEquals(installWatchappIds(context).watchId(app, SERIAL), installWatchappIds(context).watchId(app, SERIAL))
        assertEquals(installWatchappIds(context).accountId(app), installWatchappIds(context).accountId(app))
    }

    @Test
    fun withoutTheSecretFileTheIdsAreNew() {
        val before = installWatchappIds(context).accountId(app)
        assertTrue(secretFile.delete())

        assertNotEquals(before, installWatchappIds(context).accountId(app))
    }

    private companion object {
        const val SERIAL = "Q402445E027E"
    }
}
