package io.rebble.libpebblecommon.disk.pbw

import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.metadata.pbw.appinfo.PbwAppInfo
import io.rebble.libpebblecommon.metadata.pbw.manifest.PbwManifest
import com.anopticlabs.gravel.locker.checkPbwArchive
import kotlinx.io.Buffer
import kotlinx.io.RawSource
import kotlinx.io.Source
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.okio.asKotlinxIoRawSource
import kotlinx.io.readString
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.IOException
import okio.Path.Companion.toPath
import okio.SYSTEM
import okio.openZip

object DiskUtil {
    private const val MANIFEST_FILENAME = "manifest.json"
    private const val APPINFO_FILENAME = "appinfo.json"
    private val pbwJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    // Gravel: the archive's table of contents is checked before okio indexes it.
    private fun openZip(path: Path): FileSystem {
        checkPbwArchive(path)
        return FileSystem.SYSTEM.openZip(path.toString().toPath())
    }
    private fun FileSystem.platformSource(watchType: WatchType, fileName: String): RawSource {
        val filePath = fileName.toPath()
        return if (watchType == WatchType.APLITE) {
            val subPath = "aplite".toPath() / filePath
            if (metadataOrNull(subPath) != null) {
                source(subPath).asKotlinxIoRawSource()
            } else {
                source(filePath).asKotlinxIoRawSource()
            }
        } else {
            val subPath = watchType.codename.toPath() / filePath
            source(subPath).asKotlinxIoRawSource()
        }
    }

    fun getPbwManifest(pbwPath: Path, watchType: WatchType): PbwManifest? {
        val source = try {
            openZip(pbwPath).platformSource(watchType, MANIFEST_FILENAME)
        } catch (e: IOException) {
            return null
        } catch (e: IllegalStateException) {
            // Gravel: an archive the checks refuse reads as having no manifest, as one okio cannot open does.
            return null
        }.buffered()
        return source.use { pbwJson.decodeFromString(source.readAtMost(MAX_MANIFEST_BYTES, MANIFEST_FILENAME)) }
    }

    fun pkjsFileExists(pbwPath: Path): Boolean {
        return openZip(pbwPath).exists("pebble-js-app.js".toPath())
    }

    /**
     * @throws IllegalStateException if pbw does not contain manifest with that watch type
     */
    fun requirePbwAppInfo(pbwPath: Path): PbwAppInfo {
        val source = try {
            openZip(pbwPath).source(APPINFO_FILENAME.toPath()).asKotlinxIoRawSource()
        } catch (e: IOException) {
            throw IllegalStateException("Pbw does not contain manifest")
        }.buffered()
        // Gravel: capped, since a small archive can expand far past its own size.
        return pbwJson.decodeFromString(source.use { it.readAtMost(MAX_APPINFO_BYTES, APPINFO_FILENAME) })
    }

    /**
     * @throws IllegalStateException if pbw does not contain binary blob with that name for that watch type
     */
    fun requirePbwBinaryBlob(pbwPath: Path, watchType: WatchType, blobName: String): Source {
        return try {
            openZip(pbwPath).platformSource(watchType, blobName).buffered()
        } catch (e: IOException) {
            throw IllegalStateException("Pbw does not contain binary blob $blobName for watch type $watchType")
        }
    }

    fun requirePbwPKJSFile(pbwPath: Path): Source {
        val source = try {
            openZip(pbwPath).source("pebble-js-app.js".toPath()).asKotlinxIoRawSource()
        } catch (e: IOException) {
            throw IllegalStateException("Pbw does not contain JS file")
        }.buffered()
        return source
    }
}

/** Gravel: the largest appinfo.json read from a PBW. */
const val MAX_APPINFO_BYTES = 1024L * 1024

/** Gravel: the largest manifest.json read from a PBW or a firmware file. */
const val MAX_MANIFEST_BYTES = 1024L * 1024

/** Gravel: a file in a PBW is over the cap it is read with. */
class OverCapException(message: String) : IllegalStateException(message)

/** The rest of this source, the file [name], as text; throws [OverCapException] once more than [limit] bytes arrive. */
internal fun Source.readAtMost(limit: Long, name: String): String {
    val buffer = Buffer()
    while (readAtMostTo(buffer, 8192) != -1L) {
        if (buffer.size > limit) throw OverCapException("$name is over $limit bytes")
    }
    return buffer.readString()
}
