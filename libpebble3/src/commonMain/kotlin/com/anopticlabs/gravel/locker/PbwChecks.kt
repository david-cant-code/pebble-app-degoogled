package com.anopticlabs.gravel.locker

import io.rebble.libpebblecommon.disk.PbwBinHeader
import io.rebble.libpebblecommon.disk.pbw.OverCapException
import io.rebble.libpebblecommon.disk.pbw.PbwApp
import io.rebble.libpebblecommon.metadata.WatchType
import kotlinx.io.Buffer
import kotlinx.io.Source
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import okio.FileHandle
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.SYSTEM
import kotlin.uuid.Uuid

/** Most entries a PBW's archive may list. */
const val MAX_PBW_ENTRIES = 1000

/** Longest entry name, in bytes, a PBW's archive may list. */
const val MAX_PBW_ENTRY_NAME = 256

/** Most folders deep an entry name in a PBW's archive may be. */
const val MAX_PBW_ENTRY_DEPTH = 8

/** Largest phone-side code (pebble-js-app.js) a PBW may hold. */
const val MAX_PKJS_BYTES = 8L * 1024 * 1024

/** Largest PBW Gravel downloads from an app store. */
const val MAX_PBW_DOWNLOAD_BYTES = 32L * 1024 * 1024

private const val EOCD_SIGNATURE = 0x06054b50
private const val EOCD_SIZE = 22
private const val ZIP64_LOCATOR_SIGNATURE = 0x07064b50
private const val ZIP64_LOCATOR_SIZE = 20
private const val ENTRY_SIGNATURE = 0x02014b50
private const val ENTRY_SIZE = 46
private const val SLASH = '/'.code.toByte()
private const val BACKSLASH = '\\'.code.toByte()

/**
 * Throws IllegalStateException unless [path] is a zip archive with no zip64 end-of-central-directory locator whose
 * table of contents lists at most [MAX_PBW_ENTRIES] entries, each named in at most [MAX_PBW_ENTRY_NAME] bytes and at
 * most [MAX_PBW_ENTRY_DEPTH] folders deep; a file that cannot be opened throws okio's IOException. okio's zip file
 * system indexes every parent directory of every entry name when it opens an archive (okio 3.18.0, ZipFilesKt.openZip
 * and buildIndex), and its path parser splits names on both '/' and '\' (okio 3.18.0, okio.internal.-Path toPath,
 * ANY_SLASH), so both count as folders here. The entries are read the way openZip reads them, from the end record's
 * count and offset.
 */
fun checkPbwArchive(path: Path) {
    FileSystem.SYSTEM.openReadOnly(path.toString().toPath()).use { handle ->
        val size = handle.size()
        val tailSize = minOf(size, (EOCD_SIZE + 0xFFFF).toLong()).toInt()
        val tailStart = size - tailSize
        val tail = handle.readFully(tailStart, tailSize)
        val eocd = (tailSize - EOCD_SIZE downTo 0).firstOrNull { tail.int(it) == EOCD_SIGNATURE }
        checkNotNull(eocd) { "not a zip archive" }
        val locatorAt = tailStart + eocd - ZIP64_LOCATOR_SIZE
        if (locatorAt >= 0) {
            check(handle.readFully(locatorAt, 4).int(0) != ZIP64_LOCATOR_SIGNATURE) { "zip64 archive" }
        }
        val entries = tail.short(eocd + 10)
        check(entries <= MAX_PBW_ENTRIES) { "$entries entries" }
        var offset = tail.int(eocd + 16).toLong() and 0xFFFFFFFFL
        repeat(entries) {
            check(offset + ENTRY_SIZE <= size) { "entry past the end" }
            val header = handle.readFully(offset, ENTRY_SIZE)
            check(header.int(0) == ENTRY_SIGNATURE) { "bad entry" }
            val nameLength = header.short(28)
            check(nameLength <= MAX_PBW_ENTRY_NAME) { "entry name of $nameLength bytes" }
            val depth = handle.readFully(offset + ENTRY_SIZE, nameLength).count { it == SLASH || it == BACKSLASH }
            check(depth <= MAX_PBW_ENTRY_DEPTH) { "entry name $depth folders deep" }
            offset += ENTRY_SIZE + nameLength + header.short(30) + header.short(32)
        }
    }
}

/**
 * Whether every app and worker binary a platform's manifest in this PBW names carries the app id its appinfo.json names.
 * A PBW with none does.
 */
fun PbwApp.binariesNameItsAppId(): Boolean {
    val id = Uuid.parse(info.uuid)
    return WatchType.entries.all { type ->
        sequenceOf<() -> Source?>({ getBinaryFor(type) }, { getWorkerFor(type) }).all { open ->
            open()?.use { PbwBinHeader.parseFileHeader(it.readByteArray(PbwBinHeader.SIZE).asUByteArray()).uuid.get() == id } ?: true
        }
    }
}

/**
 * Whether this PBW's appinfo.json names the app [id], however its uuid is capitalized; a malformed uuid names no app.
 * Throws if appinfo.json cannot be read.
 */
fun PbwApp.namesApp(id: Uuid): Boolean = Uuid.parseOrNull(info.uuid) == id

/**
 * The Android packages this PBW's appinfo.json names as companions of the app [id]; none if it names another app.
 * Throws if appinfo.json cannot be read.
 */
fun PbwApp.companionPackagesFor(id: Uuid): Set<String> =
    if (namesApp(id)) info.companionApp?.android?.apps.orEmpty().mapNotNull { it.pkg }.toSet() else emptySet()

/** Whether this PBW's phone-side code, if it has any, is at most [MAX_PKJS_BYTES]. */
fun PbwApp.pkjsWithinLimit(): Boolean {
    if (!hasPKJS) return true
    getPKJSFile().use { source ->
        val buffer = Buffer()
        var total = 0L
        while (true) {
            val read = source.readAtMostTo(buffer, 64 * 1024)
            if (read == -1L) return true
            total += read
            if (total > MAX_PKJS_BYTES) return false
            buffer.clear()
        }
    }
}

/** Whether [path] is an extracted copy of an app's phone-side code that is at most [MAX_PKJS_BYTES]. */
fun isUsablePkjsCopy(path: Path): Boolean =
    SystemFileSystem.metadataOrNull(path)?.let { it.isRegularFile && it.size <= MAX_PKJS_BYTES } ?: false

/** Why Gravel's own checks refuse a PBW. MetadataTooLarge: its appinfo.json or a manifest.json is over its cap. */
enum class PbwRefusal { BinaryNamesAnotherApp, CodeTooLarge, MetadataTooLarge, Unreadable }

/**
 * The first of Gravel's own checks this PBW fails ([binariesNameItsAppId], [pkjsWithinLimit]), or null if none. A check
 * that cannot read the file gives [PbwRefusal.MetadataTooLarge] when an appinfo.json or manifest.json is over its cap,
 * and [PbwRefusal.Unreadable] otherwise.
 */
fun PbwApp.gravelRefusal(): PbwRefusal? = runCatching {
    when {
        !binariesNameItsAppId() -> PbwRefusal.BinaryNamesAnotherApp
        !pkjsWithinLimit() -> PbwRefusal.CodeTooLarge
        else -> null
    }
}.getOrElse { if (it is OverCapException) PbwRefusal.MetadataTooLarge else PbwRefusal.Unreadable }

fun PbwApp.passesGravelChecks(): Boolean = gravelRefusal() == null

private fun FileHandle.readFully(offset: Long, count: Int): ByteArray {
    val bytes = ByteArray(count)
    var done = 0
    while (done < count) {
        val read = read(offset + done, bytes, done, count - done)
        check(read > 0) { "archive ends early" }
        done += read
    }
    return bytes
}

private fun ByteArray.short(at: Int): Int = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)

private fun ByteArray.int(at: Int): Int = short(at) or (short(at + 2) shl 16)
