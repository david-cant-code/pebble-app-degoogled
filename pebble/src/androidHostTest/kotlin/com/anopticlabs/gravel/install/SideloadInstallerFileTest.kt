package com.anopticlabs.gravel.install

import com.anopticlabs.gravel.locker.MAX_PKJS_BYTES
import io.rebble.libpebblecommon.disk.pbw.MAX_MANIFEST_BYTES
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import io.rebble.libpebblecommon.locker.PermissionSetting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** The install steps with their default reading of a real app file: the file's own checks decide what is shown. */
class SideloadInstallerFileTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val files = mutableListOf<File>()
    private val appId = Uuid.random()

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        files.forEach { it.delete() }
    }

    private class Target : SideloadTarget {
        override suspend fun installedApp(id: Uuid): InstalledApp? = null
        override suspend fun permissionSetting(id: Uuid, type: LockerAppPermissionType) = PermissionSetting.FollowGlobal
        override fun classicPebbleKitOn() = false
        override suspend fun sideload(file: Path, permissions: Map<LockerAppPermissionType, PermissionSetting>) = true
        override fun languageWatch(): LanguageWatch? = null
        override fun installLanguagePack(watchId: String, file: Path, name: String) = false
    }

    // A PBW with a chalk binary whose header names [headerId], phone-side code of [jsBytes] bytes if any, and
    // [manifestPadding] spaces after its manifest.
    private fun pbw(headerId: Uuid, jsBytes: Int = 0, manifestPadding: Int = 0): IncomingCopy.Copied {
        val file = File.createTempFile("installer-file-test", ".pbw").also { files += it }
        val header = ByteArray(120).also { "PBLAPP".toByteArray().copyInto(it) }
        ByteBuffer.wrap(header, 104, 16).putLong(headerId.toLongs { high, _ -> high }).putLong(headerId.toLongs { _, low -> low })
        val manifest = """{"application":{"name":"pebble-app.bin","size":120,"crc":null,"timestamp":null},"resources":null,""" +
            """"debug":null,"generatedAt":null,"generatedBy":null,"manifestVersion":null,"type":null}"""
        val entries = mutableMapOf(
            "appinfo.json" to """{"uuid":"$appId","shortName":"File Test","versionLabel":"1.0","resources":{"media":[]}}""".toByteArray(),
            "chalk/manifest.json" to (manifest + " ".repeat(manifestPadding)).toByteArray(),
            "chalk/pebble-app.bin" to header,
        )
        if (jsBytes > 0) entries["pebble-js-app.js"] = ByteArray(jsBytes) { ' '.code.toByte() }
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return IncomingCopy.Copied(Path(file.path))
    }

    private fun offer(copy: IncomingCopy.Copied): Pair<SideloadInstaller, String?> = runBlocking {
        val installer = SideloadInstaller(Target(), scope)
        val sent = MutableStateFlow<List<String>>(emptyList())
        val collecting = scope.launch { installer.messages.collect { message -> sent.update { it + message } } }
        installer.offerApp { copy }
        withTimeout(10.seconds) {
            while (installer.pending.value == null && sent.value.isEmpty()) delay(20)
        }
        collecting.cancel()
        installer to sent.value.firstOrNull()
    }

    @Test
    fun aFileWhoseBinaryNamesItsAppShowsItsSteps() {
        val (installer, message) = offer(pbw(appId))
        assertEquals(null, message)
        assertIs<PendingApp>(installer.pending.value)
        installer.cancel()
    }

    @Test
    fun aFileWhoseBinaryNamesAnotherAppIsRefused() {
        val (_, message) = offer(pbw(Uuid.parse("07e0d9cb-8957-4bf7-9d42-35bf47caadfe")))
        assertEquals(DIFFERENT_APP_MESSAGE, message)
    }

    @Test
    fun aFileWithCodeOverTheCapIsRefused() {
        val (_, message) = offer(pbw(appId, jsBytes = MAX_PKJS_BYTES.toInt() + 1))
        assertEquals(APP_TOO_LARGE_MESSAGE, message)
    }

    @Test
    fun aFileWithAManifestOverTheCapIsRefusedAsTooLarge() {
        val (_, message) = offer(pbw(appId, manifestPadding = MAX_MANIFEST_BYTES.toInt()))
        assertEquals(APP_TOO_LARGE_MESSAGE, message)
    }
}
