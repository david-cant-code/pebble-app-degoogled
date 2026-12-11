package com.anopticlabs.gravel.install

import com.eygraber.uri.Uri
import coredevices.analytics.CoreAnalytics
import coredevices.database.AppstoreSourceDao
import coredevices.pebble.RealPebbleDeepLinkHandler
import coredevices.pebble.account.PebbleAccount
import coredevices.pebble.ui.PebbleNavBarRoutes
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import io.rebble.libpebblecommon.locker.PermissionSetting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.RawSource
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import java.io.ByteArrayOutputStream
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** RealPebbleDeepLinkHandler handed files by other apps, with a fake provider and a real store and installer. */
class IncomingFileHandlerTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val directory = Path(SystemTemporaryDirectory, "incoming-handler-test-${Uuid.random()}")
    private val installer = SideloadInstaller(Target, scope)
    private val messages = MutableStateFlow<List<String>>(emptyList())

    @BeforeTest
    fun collectMessages() {
        scope.launch { installer.messages.collect { message -> messages.update { it + message } } }
    }

    @AfterTest
    fun cleanUp() {
        scope.cancel()
        if (SystemFileSystem.exists(directory)) {
            SystemFileSystem.list(directory).forEach { SystemFileSystem.delete(it) }
            SystemFileSystem.delete(directory)
        }
    }

    private inline fun <reified T : Any> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("${method.name} is not used here")
        } as T

    private object Target : SideloadTarget {
        override suspend fun installedApp(id: Uuid): InstalledApp? = null
        override suspend fun permissionSetting(id: Uuid, type: LockerAppPermissionType) = PermissionSetting.FollowGlobal
        override fun classicPebbleKitOn() = false
        override suspend fun sideload(file: Path, permissions: Map<LockerAppPermissionType, PermissionSetting>) = true
        override fun languageWatch(): LanguageWatch = LanguageWatch("watch", "Watch")
        override fun installLanguagePack(watchId: String, file: Path, name: String) = false
    }

    // A provider that serves each link's [files] entry, after [gates] lets it go if it has one; [closed] lists the links
    // whose source was closed.
    private class Reader(
        val files: Map<String, ByteArray> = emptyMap(),
        val gates: Map<String, CompletableDeferred<Unit>> = emptyMap(),
        val name: suspend () -> String? = { null },
        val open: (suspend (String) -> RawSource?)? = null,
    ) : IncomingFileReader {
        val closed = MutableStateFlow<Set<String>>(emptySet())
        override fun accepts(uri: Uri) = true
        override suspend fun displayName(uri: Uri): String? = name()
        override suspend fun open(uri: Uri): RawSource? {
            val segment = uri.lastPathSegment!!
            open?.let { return it(segment) }
            gates[segment]?.await()
            val bytes = Buffer().apply { write(files.getValue(segment)) }
            return object : RawSource by bytes {
                override fun close() {
                    closed.update { it + segment }
                }
            }
        }
    }

    private fun handler(reader: IncomingFileReader, deadline: Duration = INCOMING_FILE_DEADLINE) = RealPebbleDeepLinkHandler(
        unused<PebbleAccount>(), unused<LibPebble>(), unused<CoreAnalytics>(), unused<AppstoreSourceDao>(),
        IncomingFiles(reader, IncomingFileStore(directory)), installer, deadline = deadline,
    )

    private fun link(name: String) = Uri.parse("content://com.example.files/document/$name")

    private suspend fun waitFor(what: String, condition: () -> Boolean) {
        withTimeout(10.seconds) { while (!condition()) delay(20) }
    }

    private fun files(): List<Path> = if (SystemFileSystem.exists(directory)) SystemFileSystem.list(directory).toList() else emptyList()

    @Test
    fun aNameLookupThatBlocksPastTheDeadlineIsRefused() = runBlocking {
        val release = CountDownLatch(1)
        try {
            val handler = handler(Reader(name = { release.await(); "fw.pbz" }), deadline = 1.seconds)
            handler.handle(Uri.parse("content://com.example.files/document/7"))
            waitFor("the refusal") { messages.value.isNotEmpty() }
            assertEquals(listOf(COULD_NOT_OPEN_FILE_MESSAGE), messages.value)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun aCopyThatRunsPastTheDeadlineIsRefused() = runBlocking {
        val never = CompletableDeferred<Unit>()
        val handler = handler(Reader(files = mapOf("app.pbw" to byteArrayOf(1)), gates = mapOf("app.pbw" to never)), deadline = 1.seconds)
        handler.handle(link("app.pbw"))
        waitFor("the refusal") { messages.value.isNotEmpty() }
        assertEquals(listOf(COULD_NOT_OPEN_FILE_MESSAGE), messages.value)
    }

    @Test
    fun aFirmwareCopyThatThrowsShowsAMessageAndReachesNoUncaughtHandler() = runBlocking {
        val uncaught = mutableListOf<Throwable>()
        val earlier = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> synchronized(uncaught) { uncaught += e } }
        try {
            val handler = handler(Reader(open = { throw IOException("provider failed") }))
            handler.handle(link("fw.pbz"))
            waitFor("the message") { messages.value.isNotEmpty() }
            delay(200)
            assertEquals(listOf(COULD_NOT_OPEN_FILE_MESSAGE), messages.value)
            assertEquals(emptyList(), synchronized(uncaught) { uncaught.toList() })
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(earlier)
        }
    }

    private fun overlappingFirmware(takeTheLaterOne: (RealPebbleDeepLinkHandler) -> Unit) = runBlocking {
        val first = CompletableDeferred<Unit>()
        val reader = Reader(files = mapOf("a.pbz" to byteArrayOf(1), "b.pbz" to byteArrayOf(2)), gates = mapOf("a.pbz" to first))
        val handler = handler(reader)
        handler.handle(link("a.pbz"))
        handler.handle(link("b.pbz"))
        waitFor("the later file to wait") { handler.pendingFirmwareSideload.value?.fileName == "b.pbz" }
        takeTheLaterOne(handler)
        val pending = handler.pendingFirmwareSideload.value
        first.complete(Unit)
        waitFor("the earlier copy to finish") { "a.pbz" in reader.closed.value }
        delay(200)
        assertEquals(pending, handler.pendingFirmwareSideload.value)
        assertEquals(listOfNotNull(pending?.file), files())
    }

    @Test
    fun aFirmwareFileThatArrivedEarlierButCopiedLaterDoesNotReplaceTheWaitingOne() = overlappingFirmware { }

    @Test
    fun aFirmwareFileThatArrivedEarlierButCopiedLaterIsNotShownAfterTheLaterOneWasAnswered() =
        overlappingFirmware { it.dismissPendingFirmwareSideload(it.pendingFirmwareSideload.value!!) }

    @Test
    fun stepsThatAreReadyBringTheHomeScreenForward() = runBlocking {
        for ((name, bytes) in listOf("fr.pbl" to byteArrayOf(1), "app.pbw" to pbw())) {
            val handler = handler(Reader(files = mapOf(name to bytes)))
            handler.handle(link(name))
            waitFor("the steps for $name") { installer.pending.value != null }
            waitFor("the home screen for $name") { handler.navigateToPebbleDeepLink.value != null }
            assertEquals(PebbleNavBarRoutes.WatchesRoute, handler.navigateToPebbleDeepLink.value?.route, name)
            installer.cancel()
            waitFor("the steps for $name to end") { installer.pending.value == null }
        }
    }

    @Test
    fun aFileThatIsRefusedOpensNoScreen() = runBlocking {
        val handler = handler(Reader(files = mapOf("app.pbw" to "not a zip".encodeToByteArray())))
        handler.handle(link("app.pbw"))
        waitFor("the refusal") { messages.value.isNotEmpty() }
        delay(200)
        assertNull(handler.navigateToPebbleDeepLink.value)
        assertFalse(installer.pending.value != null)
    }

    // A PBW whose appinfo and chalk binary header name one id.
    private fun pbw(): ByteArray {
        val id = Uuid.random()
        val header = ByteArray(120).also { "PBLAPP".toByteArray().copyInto(it) }
        ByteBuffer.wrap(header, 104, 16).putLong(id.toLongs { high, _ -> high }).putLong(id.toLongs { _, low -> low })
        val manifest = """{"application":{"name":"pebble-app.bin","size":120,"crc":null,"timestamp":null},"resources":null,""" +
            """"debug":null,"generatedAt":null,"generatedBy":null,"manifestVersion":null,"type":null}"""
        val entries = mapOf(
            "appinfo.json" to """{"uuid":"$id","shortName":"A","versionLabel":"1.0","resources":{"media":[]}}""".toByteArray(),
            "chalk/manifest.json" to manifest.toByteArray(),
            "chalk/pebble-app.bin" to header,
        )
        return ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                entries.forEach { (entryName, bytes) ->
                    zip.putNextEntry(ZipEntry(entryName))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
        }.toByteArray()
    }
}
