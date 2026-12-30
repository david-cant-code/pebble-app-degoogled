package com.anopticlabs.gravel.pkjs

import kotlinx.coroutines.test.runTest
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.uuid.Uuid

class WatchesToClearFileTest {
    private val dir: File = Files.createTempDirectory("watches-to-clear-test").toFile()
    private val file = File(dir, "watches")
    private val apps = mapOf(Uuid.random() to setOf("AA:BB", "CC:DD"), Uuid.random() to setOf("AA:BB"))

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun aLaterProcessReadsWhatWasSaved() = runTest {
        assertEquals(emptyMap(), WatchesToClearFile(file).load())

        WatchesToClearFile(file).save(apps)
        assertEquals(apps, WatchesToClearFile(file).load())

        WatchesToClearFile(file).save(emptyMap())
        assertEquals(emptyMap(), WatchesToClearFile(file).load())
    }

    @Test
    fun aDamagedFileCountsAsEmpty() {
        for (damaged in listOf("", "{", "[]", """{"not a uuid":["AA:BB"]}""")) {
            file.writeText(damaged)
            assertEquals(emptyMap(), WatchesToClearFile(file).load(), damaged)
        }
    }

    @Test
    fun aFailedSaveIsReported() = runTest {
        val unwritable = File(File(dir, "not-a-directory").apply { writeText("x") }, "watches")
        assertFailsWith<IOException> { WatchesToClearFile(unwritable).save(apps) }
        // The new file is written and cannot be moved into place.
        val directory = File(dir, "a-directory").apply { mkdir() }
        assertFailsWith<IOException> { WatchesToClearFile(directory).save(apps) }
    }
}
