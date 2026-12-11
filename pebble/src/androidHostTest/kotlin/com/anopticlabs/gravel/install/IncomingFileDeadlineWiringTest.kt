package com.anopticlabs.gravel.install

import com.eygraber.uri.Uri
import coredevices.analytics.CoreAnalytics
import coredevices.database.AppstoreSourceDao
import coredevices.pebble.RealPebbleDeepLinkHandler
import coredevices.pebble.account.PebbleAccount
import io.rebble.libpebblecommon.connection.LibPebble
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
import kotlinx.io.Buffer
import kotlinx.io.RawSource
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.uuid.Uuid

/** The link handler's deadline for a handed file, which runs from the file's arrival through its name lookup. */
class IncomingFileDeadlineWiringTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val directory = Path(SystemTemporaryDirectory, "deadline-wiring-test-${Uuid.random()}")
    private val clock = TestTimeSource()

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
        override fun languageWatch(): LanguageWatch? = null
        override fun installLanguagePack(watchId: String, file: Path, name: String) = false
    }

    // A provider whose name lookup takes [lookup] on the handler's clock and reports [name]; its file holds no app.
    private inner class SlowNameReader(private val lookup: Duration, private val name: String) : IncomingFileReader {
        override fun accepts(uri: Uri) = true
        override suspend fun displayName(uri: Uri): String {
            clock += lookup
            return name
        }
        override suspend fun open(uri: Uri): RawSource = Buffer().apply { write("not a zip".encodeToByteArray()) }
    }

    // What the handler shows after it is handed the file [name], whose name takes [lookup] to read: the installer's
    // first message, or WAITING_FIRMWARE once a firmware file waits for its question.
    private fun outcomeAfterANameLookupOf(lookup: Duration, name: String): String = runBlocking {
        val installer = SideloadInstaller(Target, scope)
        val shown = MutableStateFlow<List<String>>(emptyList())
        val collecting = scope.launch { installer.messages.collect { message -> shown.update { it + message } } }
        val handler = RealPebbleDeepLinkHandler(
            unused<PebbleAccount>(), unused<LibPebble>(), unused<CoreAnalytics>(), unused<AppstoreSourceDao>(),
            IncomingFiles(SlowNameReader(lookup, name), IncomingFileStore(directory)), installer, clock,
        )
        handler.handle(Uri.parse("content://com.example.files/document/7"))
        val outcome = withTimeout(10.seconds) {
            while (shown.value.isEmpty() && handler.pendingFirmwareSideload.value == null) delay(20)
            shown.value.firstOrNull() ?: WAITING_FIRMWARE
        }
        collecting.cancel()
        outcome
    }

    @Test
    fun aFileWhoseNameTakesTheWholeDeadlineIsNotCopied() {
        for (name in listOf("watchface.pbw", "fr.pbl", "fw.pbz")) {
            assertEquals(COULD_NOT_OPEN_FILE_MESSAGE, outcomeAfterANameLookupOf(INCOMING_FILE_DEADLINE + 1.seconds, name), name)
        }
    }

    @Test
    fun aFileNamedInTimeIsCopied() {
        val expected = mapOf("watchface.pbw" to NOT_AN_APP_MESSAGE, "fr.pbl" to NO_LANGUAGE_WATCH_MESSAGE, "fw.pbz" to WAITING_FIRMWARE)
        for ((name, outcome) in expected) {
            assertEquals(outcome, outcomeAfterANameLookupOf(INCOMING_FILE_DEADLINE - 30.seconds, name), name)
        }
    }

    private companion object {
        const val WAITING_FIRMWARE = "a firmware file waits for its question"
    }
}
