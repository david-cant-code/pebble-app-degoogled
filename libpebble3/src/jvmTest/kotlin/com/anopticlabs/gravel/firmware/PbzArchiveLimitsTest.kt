package com.anopticlabs.gravel.firmware

import com.anopticlabs.gravel.locker.MAX_PBW_ENTRY_DEPTH
import io.rebble.libpebblecommon.disk.pbw.MAX_MANIFEST_BYTES
import io.rebble.libpebblecommon.disk.pbw.OverCapException
import io.rebble.libpebblecommon.disk.pbz.PbzFirmware
import kotlinx.io.files.Path
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PbzArchiveLimitsTest {
    private val file = File.createTempFile("pbz-limits", ".pbz")

    @AfterTest
    fun deleteFile() {
        file.delete()
    }

    // normal_asterix_test.pbz's entries, plus or replaced by [extra].
    private fun fixtureWith(extra: Map<String, ByteArray>): Path {
        val entries = ZipFile("src/jvmTest/resources/normal_asterix_test.pbz").use { zip ->
            zip.entries().asSequence().associate { it.name to zip.getInputStream(it).readBytes() }
        } + extra
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return Path(file.path)
    }

    @Test
    fun aFirmwareFileWithAnEntryNineFoldersDeepIsRefusedBeforeItIsRead() {
        assertEquals(1, PbzFirmware(fixtureWith(mapOf("a/".repeat(MAX_PBW_ENTRY_DEPTH) + "f" to byteArrayOf(1)))).manifests.size)
        val refused = assertFailsWith<IllegalStateException> {
            PbzFirmware(fixtureWith(mapOf("a/".repeat(MAX_PBW_ENTRY_DEPTH + 1) + "f" to byteArrayOf(1)))).manifests
        }
        assertTrue("folders deep" in refused.message.orEmpty(), refused.message)
    }

    @Test
    fun aFirmwareManifestOverTheCapIsRefused() {
        val manifest = ZipFile("src/jvmTest/resources/normal_asterix_test.pbz").use { zip ->
            zip.getInputStream(zip.getEntry("manifest.json")).readBytes().decodeToString()
        }
        assertEquals(1, PbzFirmware(fixtureWith(mapOf("manifest.json" to (manifest + " ".repeat(1000)).toByteArray()))).manifests.size)
        val path = fixtureWith(mapOf("manifest.json" to (manifest + " ".repeat(MAX_MANIFEST_BYTES.toInt())).toByteArray()))
        assertTrue(file.length() < MAX_MANIFEST_BYTES / 10, "the archive should stay small: ${file.length()}")
        assertFailsWith<OverCapException> { PbzFirmware(path).manifests }
    }
}
