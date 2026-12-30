package com.anopticlabs.gravel.pkjs

import co.touchlab.kermit.Logger
import io.rebble.libpebblecommon.database.entity.LockerEntry
import io.rebble.libpebblecommon.disk.pbw.PbwApp
import io.rebble.libpebblecommon.locker.LockerPBWCache
import io.rebble.libpebblecommon.metadata.WatchType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/** Flags an app's binary carries (PebbleOS v4.48.4, pebble_process_info.h, PebbleProcessInfoFlags). */
enum class WatchappFlag(bit: Int) {
    HasWorker(4),
    JavaScriptOnWatch(10);

    val mask = 1 shl bit
}

fun interface WatchappFlags {
    suspend fun has(flag: WatchappFlag, app: LockerEntry): Boolean
}

/**
 * Goes by the app's stored listing and by its file, if the phone has it. A store can list an app without its flags, and
 * the listing is then stored with made-up ones (StoreApplication.toLockerEntry).
 */
class StoredWatchappFlags(private val pbwCache: LockerPBWCache) : WatchappFlags {
    override suspend fun has(flag: WatchappFlag, app: LockerEntry): Boolean =
        app.platforms.any { it.processInfoFlags and flag.mask != 0 } || withContext(Dispatchers.IO) { inFile(flag, app) }

    private fun inFile(flag: WatchappFlag, app: LockerEntry): Boolean = try {
        val file = pbwCache.cachedPbwFile(app.id, app.version)?.let(::PbwApp)
        file != null && WatchType.entries.any { (file.getBinaryHeaderFor(it)?.flags?.get()?.toInt() ?: 0) and flag.mask != 0 }
    } catch (e: Exception) {
        logger.w { "Could not read the flags in the file of ${app.id} (${e::class.simpleName})" }
        false
    }

    private companion object {
        val logger = Logger.withTag("WatchappFlags")
    }
}
