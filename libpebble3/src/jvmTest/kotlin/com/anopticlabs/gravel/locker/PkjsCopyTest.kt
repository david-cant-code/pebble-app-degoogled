package com.anopticlabs.gravel.locker

import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.locker.Locker
import io.rebble.libpebblecommon.locker.LockerPBWCache
import kotlinx.io.Buffer
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.uuid.Uuid

/** The phone-side code copy an app starts from, through the PBW cache's own extraction. */
class PkjsCopyTest {
    private val cache = object : LockerPBWCache(AppContext()) {
        override suspend fun handleCacheMiss(appId: Uuid, version: String, locker: Locker): Path? = null
        fun copyOf(id: Uuid) = pkjsPathForApp(id)
    }
    private val id = Uuid.random()

    @AfterTest
    fun cleanUp() = cache.deleteApp(id)

    private fun cachePbwWithCode(js: ByteArray) {
        val pbw = zipBytes(mapOf("appinfo.json" to appInfo(id).encodeToByteArray(), "pebble-js-app.js" to js))
        cache.addPBWFileForApp(id, "1.0", Buffer().apply { write(pbw) })
    }

    @Test
    fun aCopyOverTheCapIsExtractedAgain() {
        cachePbwWithCode("var a = 1;".encodeToByteArray())
        SystemFileSystem.sink(cache.copyOf(id)).buffered().use { it.write(ByteArray(MAX_PKJS_BYTES.toInt() + 1)) }
        val copy = cache.getPKJSFileForApp(id, "1.0")
        assertEquals("var a = 1;", SystemFileSystem.source(copy).buffered().use { it.readString() })
    }

    @Test
    fun codeOverTheCapIsNotExtracted() {
        cachePbwWithCode(ByteArray(MAX_PKJS_BYTES.toInt() + 1) { ' '.code.toByte() })
        assertFailsWith<IllegalStateException> { cache.getPKJSFileForApp(id, "1.0") }
        assertFalse(SystemFileSystem.exists(cache.copyOf(id)))
    }
}
