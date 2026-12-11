package com.anopticlabs.gravel.locker

import androidx.test.platform.app.InstrumentationRegistry
import io.rebble.libpebblecommon.PacketPriority
import io.rebble.libpebblecommon.connection.AppContext
import io.rebble.libpebblecommon.connection.PebbleProtocolHandler
import io.rebble.libpebblecommon.connection.endpointmanager.AppFetchProvider
import io.rebble.libpebblecommon.connection.endpointmanager.putbytes.PutBytesSession
import io.rebble.libpebblecommon.di.ConnectionCoroutineScope
import io.rebble.libpebblecommon.disk.pbw.MAX_MANIFEST_BYTES
import io.rebble.libpebblecommon.locker.Locker
import io.rebble.libpebblecommon.locker.LockerPBWCache
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.packets.AppFetchRequest
import io.rebble.libpebblecommon.packets.AppFetchResponse
import io.rebble.libpebblecommon.packets.AppFetchResponseStatus
import io.rebble.libpebblecommon.packets.PutBytesAbort
import io.rebble.libpebblecommon.packets.PutBytesAppInit
import io.rebble.libpebblecommon.packets.PutBytesCommit
import io.rebble.libpebblecommon.packets.PutBytesOutgoingPacket
import io.rebble.libpebblecommon.packets.PutBytesResponse
import io.rebble.libpebblecommon.packets.PutBytesResult
import io.rebble.libpebblecommon.protocolhelpers.PebblePacket
import io.rebble.libpebblecommon.services.AppFetchService
import io.rebble.libpebblecommon.services.PutBytesService
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.Buffer
import kotlinx.io.files.Path
import org.junit.After
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/**
 * A watch's request for an app whose cached file is refused or cannot be read, through a real AppFetchProvider and Locker over an
 * in-memory database and a fake watch that accepts what the phone sends. An exception that leaves the provider lands in
 * [escaped], where WatchManager's connection exception handler would end the watch's connection. The files sit in the
 * app's own PBW cache under random ids and are removed after.
 *
 * Run with:
 * adb shell am instrument -w -r -e class \
 *   com.anopticlabs.gravel.locker.AppFetchRefusalTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
class AppFetchRefusalTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database = testDatabase(context)
    private val escaped = mutableListOf<Throwable>()
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> synchronized(escaped) { escaped += e } },
    )
    private val ids = mutableListOf<Uuid>()
    private val cache = object : LockerPBWCache(AppContext(context)) {
        override suspend fun handleCacheMiss(appId: Uuid, version: String, locker: Locker): Path? = null
    }
    private val replies = Channel<AppFetchResponse>(Channel.UNLIMITED)
    private val sentToWatch = mutableListOf<PebblePacket>()
    private val watch: PebbleProtocolHandler = object : PebbleProtocolHandler {
        override val inboundMessages = MutableSharedFlow<PebblePacket>()
        override val rawInboundMessages = emptyFlow<ByteArray>()
        override suspend fun send(message: PebblePacket, priority: PacketPriority) {
            synchronized(sentToWatch) { sentToWatch += message }
            when (message) {
                is AppFetchResponse -> replies.send(message)
                is PutBytesOutgoingPacket -> putBytes.receivedMessages.send(PutBytesResponse().apply {
                    result.set(PutBytesResult.ACK.value)
                    cookie.set(7u)
                })
                else -> Unit
            }
        }
        override suspend fun send(message: ByteArray, priority: PacketPriority) = error("not used")
    }
    private val connection = ConnectionCoroutineScope(scope.coroutineContext)
    private val service = AppFetchService(watch, connection)
    private val putBytes: PutBytesService = PutBytesService(watch, connection)

    @After
    fun cleanUp() {
        ids.forEach(cache::deleteApp)
        scope.cancel()
        database.close()
    }

    private fun startProvider() {
        AppFetchProvider(cache, service, PutBytesSession(putBytes), connection, testLocker(context, database, cache, scope))
            .init(WatchType.BASALT)
    }

    // Caches a file of [entries] (given the new app's id) plus an appinfo.json naming [appInfoId] (by default the app's
    // own id), after [edit], and returns the app's id.
    private fun cacheApp(
        entries: (Uuid) -> Map<String, ByteArray>,
        appInfoId: Uuid? = null,
        edit: (ByteArray) -> ByteArray = { it },
    ): Uuid {
        val id = Uuid.random().also { ids += it }
        val bytes = edit(zipBytes(entries(id) + ("appinfo.json" to appInfo(appInfoId ?: id).encodeToByteArray())))
        // No locker entry, so the provider looks the file up at the empty version.
        cache.addPBWFileForApp(id, "", Buffer().apply { write(bytes) })
        assertNotNull(cache.cachedPbwFile(id, ""), "the test file is not where the provider looks")
        return id
    }

    private suspend fun replyTo(id: Uuid): UByte {
        service.receivedMessages.send(AppFetchRequest().apply { uuid.set(id); appId.set(1u) })
        return withTimeout(10.seconds) { replies.receive() }.status.get()
    }

    private fun replyFor(
        entries: (Uuid) -> Map<String, ByteArray>,
        appInfoId: Uuid? = null,
        edit: (ByteArray) -> ByteArray = { it },
    ): UByte = runBlocking {
        startProvider()
        replyTo(cacheApp(entries, appInfoId, edit))
    }

    @Test
    fun aFileThatPassesEveryCheckStartsSending() {
        assertEquals(AppFetchResponseStatus.START.value, replyFor({ validBasaltApp(it) }))
    }

    @Test
    fun aRefusedArchiveIsAnsweredWithNoData() {
        val reply = replyFor({ validBasaltApp(it) + (0..MAX_PBW_ENTRIES).associate { "f$it" to byteArrayOf() } })
        assertEquals(AppFetchResponseStatus.NO_DATA.value, reply)
    }

    @Test
    fun aManifestOverItsCapIsAnsweredWithNoData() {
        val manifest = manifest() + " ".repeat(MAX_MANIFEST_BYTES.toInt())
        assertEquals(AppFetchResponseStatus.NO_DATA.value, replyFor({ mapOf("basalt/manifest.json" to manifest.encodeToByteArray()) }))
    }

    @Test
    fun aDamagedManifestIsAnsweredWithNoData() {
        val reply = replyFor({ validBasaltApp(it) }) { damageEntryData(it, "basalt/manifest.json") }
        assertEquals(AppFetchResponseStatus.NO_DATA.value, reply)
    }

    @Test
    fun aManifestThatIsNotOneIsAnsweredWithNoData() {
        assertEquals(AppFetchResponseStatus.NO_DATA.value, replyFor({ mapOf("basalt/manifest.json" to "not json".encodeToByteArray()) }))
    }

    @Test
    fun aBinaryThatNamesAnotherAppIsAnsweredWithNoData() {
        assertEquals(AppFetchResponseStatus.NO_DATA.value, replyFor({ validBasaltApp(Uuid.random()) }))
    }

    @Test
    fun aFileForAnotherAppThanTheOneAskedForIsAnsweredWithNoData() {
        val other = Uuid.random()
        assertEquals(AppFetchResponseStatus.NO_DATA.value, replyFor({ validBasaltApp(other) }, appInfoId = other))
    }

    @Test
    fun phoneSideCodeOverItsCapIsAnsweredWithNoData() {
        val code = "pebble-js-app.js" to ByteArray(MAX_PKJS_BYTES.toInt() + 1) { ' '.code.toByte() }
        assertEquals(AppFetchResponseStatus.NO_DATA.value, replyFor({ validBasaltApp(it) + code }))
    }

    @Test
    fun aBinaryThatFailsToReadWhileItIsSentLeavesTheProviderRunning() = runBlocking<Unit> {
        startProvider()
        val binary = 64 * 1024
        val damaged = cacheApp({ validBasaltApp(it, binary, declaredSize = binary + (1 shl 20)) }) {
            claimLongerLastEntry(it, "basalt/pebble-app.bin")
        }
        assertEquals(AppFetchResponseStatus.START.value, replyTo(damaged))
        // Requests are handled one at a time, so this reply also means the damaged one has finished.
        val refused = cacheApp({ mapOf("basalt/manifest.json" to "not json".encodeToByteArray()) })
        assertEquals(AppFetchResponseStatus.NO_DATA.value, replyTo(refused))
        val toWatch = synchronized(sentToWatch) { sentToWatch.toList() }
        assertTrue(toWatch.any { it is PutBytesAppInit }, "sending never started")
        assertTrue(toWatch.none { it is PutBytesCommit }, "the damaged binary was sent whole")
        assertEquals(listOf(7u), toWatch.filterIsInstance<PutBytesAbort>().map { it.cookie.get() })
        assertEquals(emptyList(), synchronized(escaped) { escaped.toList() })
    }

    private companion object {
        fun manifest(size: Int = 120) = """{"application":{"name":"pebble-app.bin","size":$size,"crc":null,"timestamp":null},""" +
            """"resources":null,"debug":null,"generatedAt":null,"generatedBy":null,"manifestVersion":null,"type":null}"""

        // A basalt binary of [binaryBytes] (at least its header) whose header names [id], and a manifest giving its size
        // as [declaredSize].
        fun validBasaltApp(id: Uuid, binaryBytes: Int = 120, declaredSize: Int = binaryBytes): Map<String, ByteArray> {
            val binary = ByteArray(binaryBytes).also { "PBLAPP".toByteArray().copyInto(it) }
            ByteBuffer.wrap(binary, 104, 16).putLong(id.toLongs { high, _ -> high }).putLong(id.toLongs { _, low -> low })
            return mapOf("basalt/manifest.json" to manifest(declaredSize).encodeToByteArray(), "basalt/pebble-app.bin" to binary)
        }

        // [zip] with [name] re-stored last and uncompressed, both of its size records claiming a megabyte more than it
        // holds: its header reads, and a read to the claimed size runs out of data.
        fun claimLongerLastEntry(zip: ByteArray, name: String): ByteArray {
            val entries = java.util.zip.ZipInputStream(zip.inputStream()).use { input ->
                generateSequence { input.nextEntry }.associate { it.name to input.readBytes() }
            }
            val out = java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(out).use { zipOut ->
                (entries - name + (name to entries.getValue(name))).forEach { (entryName, bytes) ->
                    zipOut.putNextEntry(java.util.zip.ZipEntry(entryName).apply {
                        if (entryName == name) {
                            method = java.util.zip.ZipEntry.STORED
                            size = bytes.size.toLong()
                            compressedSize = bytes.size.toLong()
                            crc = java.util.zip.CRC32().apply { update(bytes) }.value
                        }
                    })
                    zipOut.write(bytes)
                    zipOut.closeEntry()
                }
            }
            val bytes = out.toByteArray()
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val claimed = entries.getValue(name).size + (1 shl 20)
            val text = String(bytes, Charsets.ISO_8859_1)
            val local = text.indexOf(name) - 30
            check(buffer.getInt(local) == 0x04034b50) { "no local header before $name" }
            buffer.putInt(local + 18, claimed).putInt(local + 22, claimed)
            val central = text.lastIndexOf(name) - 46
            check(buffer.getInt(central) == 0x02014b50) { "no directory record for $name" }
            buffer.putInt(central + 20, claimed).putInt(central + 24, claimed)
            return bytes
        }

        // [zip] with the first byte of [name]'s compressed data set to 0xFF, a deflate block type that does not exist.
        fun damageEntryData(zip: ByteArray, name: String): ByteArray {
            val nameAt = String(zip, Charsets.ISO_8859_1).indexOf(name)
            val headerAt = nameAt - 30
            val header = ByteBuffer.wrap(zip).order(ByteOrder.LITTLE_ENDIAN)
            check(header.getInt(headerAt) == 0x04034b50) { "no local header before $name" }
            val dataAt = nameAt + name.length + header.getShort(headerAt + 28)
            return zip.copyOf().also { it[dataAt] = 0xFF.toByte() }
        }
    }
}
