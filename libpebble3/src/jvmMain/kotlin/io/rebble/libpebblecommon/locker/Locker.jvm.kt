package io.rebble.libpebblecommon.locker

import io.rebble.libpebblecommon.connection.AppContext
import kotlinx.io.files.Path
import kotlin.io.path.createTempDirectory

// Gravel: a new temporary folder on each call, so jvm tests can build a PBW cache.
actual fun getLockerPBWCacheDirectory(context: AppContext): Path = Path(createTempDirectory("libpebble3-pbw").toString())

actual fun getLockerPBWCacheLegacyDirectory(context: AppContext): Path? {
    TODO("Not yet implemented")
}