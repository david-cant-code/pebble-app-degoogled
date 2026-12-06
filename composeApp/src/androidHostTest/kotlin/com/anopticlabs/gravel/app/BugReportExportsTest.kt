package com.anopticlabs.gravel.app

import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.writeString
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BugReportExportsTest {
    private val dir = Path(SystemTemporaryDirectory, "bugreports-test-${Random.nextLong().toULong()}")

    @AfterTest
    fun cleanUp() {
        if (SystemFileSystem.exists(dir)) deleteTree(dir)
    }

    private fun deleteTree(path: Path) {
        if (SystemFileSystem.metadataOrNull(path)?.isDirectory == true) SystemFileSystem.list(path).forEach { deleteTree(it) }
        SystemFileSystem.delete(path)
    }

    private fun write(path: Path) = SystemFileSystem.sink(path).buffered().use { it.writeString("x") }

    @Test
    fun deletesTheExportZipsAndNothingElse() {
        SystemFileSystem.createDirectories(dir)
        val names = listOf("bug-report-2026-11-01T10:00:00Z.zip", "bug-report-2.zip", "bug-report-notes.txt", "other.zip")
        names.forEach { write(Path(dir, it)) }

        assertTrue(deleteBugReportExports(dir))

        assertEquals(setOf("bug-report-notes.txt", "other.zip"), SystemFileSystem.list(dir).map { it.name }.toSet())
    }

    @Test
    fun aMissingDirectoryIsFine() {
        assertTrue(deleteBugReportExports(dir))
    }

    @Test
    fun anExportThatCannotBeDeletedIsReportedAndTheOthersStillGo() {
        // A non-empty directory cannot be deleted. One is made first and one last, so the listing, unsorted, puts one
        // before the deletable exports.
        fun stuck(name: String) = Path(dir, name).also { SystemFileSystem.createDirectories(it); write(Path(it, "inside")) }
        stuck("bug-report-stuck-1.zip")
        listOf("bug-report-1.zip", "bug-report-2.zip", "bug-report-3.zip").forEach { write(Path(dir, it)) }
        stuck("bug-report-stuck-2.zip")

        assertFalse(deleteBugReportExports(dir))

        assertEquals(setOf("bug-report-stuck-1.zip", "bug-report-stuck-2.zip"), SystemFileSystem.list(dir).map { it.name }.toSet())
    }
}
