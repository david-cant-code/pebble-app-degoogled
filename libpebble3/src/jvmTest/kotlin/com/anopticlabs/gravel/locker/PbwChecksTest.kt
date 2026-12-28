package com.anopticlabs.gravel.locker

import io.rebble.libpebblecommon.disk.pbw.MAX_APPINFO_BYTES
import io.rebble.libpebblecommon.disk.pbw.MAX_MANIFEST_BYTES
import io.rebble.libpebblecommon.disk.pbw.PbwApp
import io.rebble.libpebblecommon.metadata.WatchType
import kotlinx.io.files.Path
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class PbwChecksTest {
    private val file = File.createTempFile("pbw-checks", ".pbw")
    private val appId = Uuid.parse("5bfacb04-9449-461e-b3e6-7637d490ed53")
    private val appInfo = """{"uuid":"$appId","shortName":"A","versionLabel":"1.0","resources":{"media":[]}}"""

    @AfterTest
    fun deleteFile() {
        file.delete()
    }

    private fun write(entries: Map<String, ByteArray>): Path {
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return Path(file.path)
    }

    // variant_chalk_only.pbw with its chalk binary's header id (bytes 104-119) set to [headerId].
    private fun fixtureWithHeaderId(headerId: Uuid?): Path {
        val entries = ZipFile("src/jvmTest/resources/variant_chalk_only.pbw").use { zip ->
            zip.entries().asSequence().associate { it.name to zip.getInputStream(it).readBytes() }
        }.toMutableMap()
        if (headerId != null) {
            val binary = entries.getValue("chalk/pebble-app.bin")
            ByteBuffer.wrap(binary, 104, 16).putLong(headerId.toLongs { high, _ -> high }).putLong(headerId.toLongs { _, low -> low })
        }
        return write(entries)
    }

    @Test
    fun binariesThatNameTheAppIdPass() {
        val pbw = PbwApp(fixtureWithHeaderId(appId))
        assertTrue(pbw.getBinaryFor(WatchType.CHALK) != null, "the fixture has no chalk binary")
        assertTrue(pbw.binariesNameItsAppId())
        assertTrue(pbw.passesGravelChecks())
    }

    @Test
    fun aBinaryThatNamesAnotherAppFails() {
        val settings = Uuid.parse("07e0d9cb-8957-4bf7-9d42-35bf47caadfe")
        assertEquals(PbwRefusal.BinaryNamesAnotherApp, PbwApp(fixtureWithHeaderId(settings)).gravelRefusal())
        assertFalse(PbwApp(fixtureWithHeaderId(null)).passesGravelChecks())
    }

    @Test
    fun aWorkerThatNamesAnotherAppFails() {
        val entries = ZipFile("src/jvmTest/resources/variant_chalk_only.pbw").use { zip ->
            zip.entries().asSequence().associate { it.name to zip.getInputStream(it).readBytes() }
        }.toMutableMap()
        val app = entries.getValue("chalk/pebble-app.bin")
        ByteBuffer.wrap(app, 104, 16).putLong(appId.toLongs { high, _ -> high }).putLong(appId.toLongs { _, low -> low })
        val worker = app.copyOf()
        ByteBuffer.wrap(worker, 104, 16).putLong(1L).putLong(2L)
        val manifest = String(entries.getValue("chalk/manifest.json"))
        entries["chalk/manifest.json"] = manifest.replaceFirst("{", """{"worker":{"name":"pebble-worker.bin","size":${worker.size},"crc":null,"timestamp":null},""").toByteArray()
        entries["chalk/pebble-worker.bin"] = worker
        val pbw = PbwApp(write(entries))
        assertTrue(pbw.getWorkerFor(WatchType.CHALK) != null, "the fixture has no worker")
        assertEquals(PbwRefusal.BinaryNamesAnotherApp, pbw.gravelRefusal())
    }

    @Test
    fun aFileNamesOnlyTheAppItsAppInfoDeclares() {
        fun withUuid(uuid: String) = PbwApp(write(mapOf("appinfo.json" to appInfo.replace("$appId", uuid).toByteArray())))
        val other = Uuid.parse("07e0d9cb-8957-4bf7-9d42-35bf47caadfe")
        // Each file is read before the next one replaces it: PbwApp reads appinfo.json on first use.
        withUuid("$appId").let {
            assertTrue(it.namesApp(appId))
            assertFalse(it.namesApp(other))
        }
        assertTrue(withUuid("$appId".uppercase()).namesApp(appId), "a capitalized uuid names the same app")
        assertFalse(withUuid("not-a-uuid").namesApp(appId))
        assertFalse(withUuid("").namesApp(appId))
        val overCap = PbwApp(write(mapOf("appinfo.json" to (appInfo + " ".repeat(MAX_APPINFO_BYTES.toInt())).toByteArray())))
        assertFailsWith<IllegalStateException> { overCap.namesApp(appId) }
    }

    @Test
    fun aFilesCompanionsAreOnlyThoseOfTheAppItNames() {
        fun withApps(apps: String) = PbwApp(
            write(mapOf("appinfo.json" to appInfo.replace("}}", """},"companionApp":{"android":{"apps":[$apps]}}}""").toByteArray())),
        )
        val two = withApps("""{"package":"com.example.one"},{},{"package":"com.example.two"}""")
        assertEquals(setOf("com.example.one", "com.example.two"), two.companionPackagesFor(appId))
        assertEquals(emptySet(), two.companionPackagesFor(Uuid.parse("07e0d9cb-8957-4bf7-9d42-35bf47caadfe")))
        assertEquals(emptySet(), PbwApp(write(mapOf("appinfo.json" to appInfo.toByteArray()))).companionPackagesFor(appId))
    }

    @Test
    fun anExtractedCodeCopyOverTheCapIsNotUsed() {
        val copy = File.createTempFile("pkjs-copy", ".js")
        try {
            copy.writeBytes(ByteArray(10))
            assertTrue(isUsablePkjsCopy(Path(copy.path)))
            copy.writeBytes(ByteArray(MAX_PKJS_BYTES.toInt() + 1))
            assertFalse(isUsablePkjsCopy(Path(copy.path)))
        } finally {
            copy.delete()
        }
        assertFalse(isUsablePkjsCopy(Path(copy.path)))
    }

    @Test
    fun aBinaryTheManifestNamesButTheArchiveLacksFails() {
        val entries = ZipFile("src/jvmTest/resources/variant_chalk_only.pbw").use { zip ->
            zip.entries().asSequence().filter { it.name != "chalk/pebble-app.bin" }
                .associate { it.name to zip.getInputStream(it).readBytes() }
        }
        assertEquals(PbwRefusal.Unreadable, PbwApp(write(entries)).gravelRefusal())
    }

    @Test
    fun phoneSideCodeOverTheCapFails() {
        val small = mapOf("appinfo.json" to appInfo.toByteArray(), "pebble-js-app.js" to "x".toByteArray())
        assertTrue(PbwApp(write(small)).pkjsWithinLimit())
        val large = small + ("pebble-js-app.js" to ByteArray(MAX_PKJS_BYTES.toInt() + 1) { ' '.code.toByte() })
        assertFalse(PbwApp(write(large)).pkjsWithinLimit())
        assertEquals(PbwRefusal.CodeTooLarge, PbwApp(write(large)).gravelRefusal())
        assertTrue(PbwApp(write(mapOf("appinfo.json" to appInfo.toByteArray()))).pkjsWithinLimit())
    }

    @Test
    fun theCapsAre1MiBForMetadataAnd8MiBForPhoneSideCode() {
        assertEquals(1024L * 1024, MAX_APPINFO_BYTES)
        assertEquals(1024L * 1024, MAX_MANIFEST_BYTES)
        assertEquals(8L * 1024 * 1024, MAX_PKJS_BYTES)
    }

    @Test
    fun anAppInfoUnderTheCapIsReadAndOneOverItIsRefused() {
        assertEquals("A", PbwApp(write(mapOf("appinfo.json" to (appInfo + " ".repeat(1000)).toByteArray()))).info.shortName)
        val path = write(mapOf("appinfo.json" to (appInfo + " ".repeat(MAX_APPINFO_BYTES.toInt())).toByteArray()))
        assertTrue(file.length() < MAX_APPINFO_BYTES / 100, "the archive should stay small: ${file.length()}")
        assertFailsWith<IllegalStateException> { PbwApp(path).info }
    }

    @Test
    fun aManifestOverTheCapIsRefused() {
        val manifest = """{"application":{"name":"pebble-app.bin","size":1}}""" + " ".repeat(MAX_MANIFEST_BYTES.toInt())
        val path = write(mapOf("appinfo.json" to appInfo.toByteArray(), "basalt/manifest.json" to manifest.toByteArray()))
        assertFailsWith<IllegalStateException> { PbwApp(path).getManifest(WatchType.BASALT) }
        assertEquals(PbwRefusal.MetadataTooLarge, PbwApp(path).gravelRefusal())
    }

    @Test
    fun anAppInfoOverTheCapIsRefusedAsTooLarge() {
        val path = write(mapOf("appinfo.json" to (appInfo + " ".repeat(MAX_APPINFO_BYTES.toInt())).toByteArray()))
        assertEquals(PbwRefusal.MetadataTooLarge, PbwApp(path).gravelRefusal())
    }

    @Test
    fun entryExtrasAndCommentsAreSkippedWhenTheTableIsWalked() {
        ZipOutputStream(file.outputStream()).use { zip ->
            listOf("appinfo.json", "a".repeat(MAX_PBW_ENTRY_NAME), "a/".repeat(MAX_PBW_ENTRY_DEPTH) + "f", "last").forEach { name ->
                zip.putNextEntry(ZipEntry(name).apply {
                    extra = byteArrayOf(0xFE.toByte(), 0xCA.toByte(), 4, 0, 1, 2, 3, 4)
                    comment = "c"
                })
                zip.write(byteArrayOf(1))
                zip.closeEntry()
            }
        }
        checkPbwArchive(Path(file.path))
    }

    @Test
    fun anArchiveWithinTheLimitsIsAccepted() {
        checkPbwArchive(write(mapOf("appinfo.json" to appInfo.toByteArray(), "a".repeat(MAX_PBW_ENTRY_NAME) to byteArrayOf(1))))
        checkPbwArchive(write((1..MAX_PBW_ENTRIES).associate { "f$it" to byteArrayOf() }))
    }

    @Test
    fun anEntryNineFoldersDeepIsRefusedAndEightIsAccepted() {
        checkPbwArchive(write(mapOf("a/".repeat(MAX_PBW_ENTRY_DEPTH) + "f" to byteArrayOf(1))))
        assertFailsWith<IllegalStateException> { checkPbwArchive(write(mapOf("a/".repeat(MAX_PBW_ENTRY_DEPTH + 1) + "f" to byteArrayOf(1)))) }
    }

    @Test
    fun backslashesCountAsFoldersToo() {
        checkPbwArchive(write(mapOf("a\\".repeat(MAX_PBW_ENTRY_DEPTH) + "f" to byteArrayOf(1))))
        assertFailsWith<IllegalStateException> { checkPbwArchive(write(mapOf("a\\".repeat(MAX_PBW_ENTRY_DEPTH + 1) + "f" to byteArrayOf(1)))) }
        val mixed = "a/a\\".repeat((MAX_PBW_ENTRY_DEPTH + 1) / 2) + "a\\".repeat((MAX_PBW_ENTRY_DEPTH + 1) % 2) + "f"
        assertFailsWith<IllegalStateException> { checkPbwArchive(write(mapOf(mixed to byteArrayOf(1)))) }
    }

    @Test
    fun aRefusedArchiveReadsAsHavingNoManifest() {
        val manifest = ("""{"application":{"name":"pebble-app.bin","size":1,"crc":null,"timestamp":null},"resources":null,""" +
            """"debug":null,"generatedAt":null,"generatedBy":null,"manifestVersion":null,"type":null}""").toByteArray()
        val entries = (0..MAX_PBW_ENTRIES).associate { "f$it" to byteArrayOf() } + ("basalt/manifest.json" to manifest)
        assertEquals(null, PbwApp(write(entries)).getManifest(WatchType.BASALT))
        assertTrue(PbwApp(write(mapOf("basalt/manifest.json" to manifest))).getManifest(WatchType.BASALT) != null, "the manifest does not parse")
    }

    @Test
    fun tooManyEntriesOrALongNameAreRefused() {
        assertFailsWith<IllegalStateException> { checkPbwArchive(write((0..MAX_PBW_ENTRIES).associate { "f$it" to byteArrayOf() })) }
        assertFailsWith<IllegalStateException> { checkPbwArchive(write(mapOf("a".repeat(MAX_PBW_ENTRY_NAME + 1) to byteArrayOf(1)))) }
        val deep = write(mapOf("appinfo.json" to appInfo.toByteArray(), "a/".repeat(1000) + "a" to byteArrayOf(1)))
        assertFailsWith<IllegalStateException> { PbwApp(deep).info }
    }

    @Test
    fun zip64RecordsAndNonArchivesAreRefused() {
        val path = write(mapOf("appinfo.json" to appInfo.toByteArray()))
        val bytes = file.readBytes()
        val eocd = (bytes.size - 22 downTo 0).first { ByteBuffer.wrap(bytes, it, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int == 0x06054b50 }
        val locator = ByteBuffer.allocate(20).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(0x07064b50).array()
        file.writeBytes(bytes.copyOfRange(0, eocd) + locator + bytes.copyOfRange(eocd, bytes.size))
        assertFailsWith<IllegalStateException> { checkPbwArchive(path) }
        file.writeBytes("not a zip".toByteArray())
        assertFailsWith<IllegalStateException> { checkPbwArchive(path) }
    }
}
