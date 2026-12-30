package com.anopticlabs.gravel

import coredevices.coreapp.TrackedTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Where watchapp IDs come from and go (DESIGN_NOTES, "Watchapp IDs"), checked as text: the binding, the ready event and
 * the debug item that copies an account token are in upstream-owned files, and the tests that run the first two and
 * read the secret's directory need a phone.
 */
class WatchappIdsSentinelTest {
    private val pkjs = "libpebble3/src/androidMain/kotlin/com/anopticlabs/gravel/pkjs"

    private fun String.withoutLineComments() = lines().filterNot { it.trim().startsWith("//") }.joinToString("\n")

    private fun bindsThisInstallsIdsAlone(module: String): Boolean {
        val code = module.withoutLineComments()
        return Regex("""single<WatchappIds>\s*\{\s*installWatchappIds\(\s*get<AppContext>\(\)\s*\.\s*context\s*\)\s*\}""").containsMatchIn(code) &&
            Regex("""\bWatchappIds>""").findAll(code).count() == 1
    }

    @Test
    fun libPebbleBindsThisInstallsWatchappIds() {
        val module = TrackedTree.file("libpebble3/src/androidMain/kotlin/io/rebble/libpebblecommon/di/LibPebbleModule.android.kt").readText()
        assertTrue(bindsThisInstallsIdsAlone(module), "platformModule no longer binds WatchappIds to installWatchappIds alone")

        val binding = "single<WatchappIds> { installWatchappIds(get<AppContext>().context) }"
        val other = "single<WatchappIds> { HmacWatchappIds { ByteArray(32) } }"
        assertTrue(binding in module, "the edits' anchor is gone")
        for (edit in listOf("// $binding\n    $other", "$binding\n    $other", other)) {
            assertFalse(bindsThisInstallsIdsAlone(module.replace(binding, edit)), edit)
        }
    }

    private val runner by lazy {
        TrackedTree.file("libpebble3/src/androidMain/kotlin/io/rebble/libpebblecommon/js/WebViewJsRunner.kt").readText()
    }

    private val tokenCall = """withContext\(Dispatchers\.IO\)\s*\{\s*publicJsInterface\s*\.\s*getWatchToken\(\)\s*\}"""
    private val idsAreTheToken = Regex("""val\s+readyDeviceIds\s*=\s*listOf\(\s*$tokenCall\s*,?\s*\)[ \t]*\n""")
    private val idsAreEncoded = Regex("""val\s+readyJson\s*=\s*Json\.encodeToString\(\s*readyDeviceIds\s*\)[ \t]*\n""")
    private val jsonIsSent = Regex("""evaluateInPage\(\s*"window\.signalReady\(\$\{readyJson\}\)"\s*\)""")
    private val deviceRead = Regex("""\b(device|identifier|serial)\b""")

    /** What signalReady's text gets wrong, line comments left out; empty when the page is sent the app's watch token alone. */
    private fun readyEventProblems(source: String): List<String> {
        val body = Regex("""override suspend fun signalReady\(\) \{\n(.*?)\n    \}""", RegexOption.DOT_MATCHES_ALL)
            .find(source)?.groupValues?.get(1)?.withoutLineComments()
            ?: return listOf("WebViewJsRunner no longer overrides signalReady")
        return buildList {
            if (!idsAreTheToken.containsMatchIn(body)) add("the ready event's list is no longer the app's watch token alone")
            if (!idsAreEncoded.containsMatchIn(body)) add("the ready event's JSON is no longer that list")
            if (!jsonIsSent.containsMatchIn(body)) add("the page is no longer sent that JSON")
            if (deviceRead.containsMatchIn(body)) add("signalReady reads the watch it runs for")
        }
    }

    private fun edited(old: String, new: String): String {
        assertTrue(old in runner, "the edit's anchor is gone: $old")
        return runner.replace(old, new)
    }

    private val list = "listOf(withContext(Dispatchers.IO) { publicJsInterface.getWatchToken() })"
    private val send = "            evaluateInPage(\"window.signalReady(\${readyJson})\")\n"
    private val addressSend = "            evaluateInPage(\"window.signalReady(['\${device.watchInfo.btAddress}'])\")\n"

    @Test
    fun theReadyEventCarriesTheAppsWatchToken() {
        assertEquals(emptyList(), readyEventProblems(runner))
    }

    @Test
    fun knownBadEditsAreNoticed() {
        val bad = listOf(
            edited(list, "listOf(device.identifier.asString)"),
            edited(list, "$list + device.watchInfo.serial"),
            edited("Json.encodeToString(readyDeviceIds)", "Json.encodeToString(listOf(device.watchInfo.serial))"),
            edited("Json.encodeToString(readyDeviceIds)", "Json.encodeToString(upstreamReadyIds())"),
            edited("window.signalReady(\${readyJson})", "window.signalReady(\${otherJson})"),
            edited(send, addressSend + send),
            edited(send, send + addressSend),
            edited(send, "            val readyJson = Json.encodeToString(listOf(device.watchInfo.btAddress))\n$send"),
        )
        bad.forEachIndexed { index, source ->
            assertTrue(readyEventProblems(source).isNotEmpty(), "bad edit $index passed")
        }
    }

    @Test
    fun harmlessRewritesPass() {
        val wrapped = "listOf(\n            withContext(Dispatchers.IO) {\n                publicJsInterface.getWatchToken()\n            },\n        )"
        assertEquals(emptyList(), readyEventProblems(edited(list, wrapped)))
        val commented = edited("        val readyJson = ", "        // not the watch's identifier or serial\n        val readyJson = ")
        assertEquals(emptyList(), readyEventProblems(commented))
    }

    @Test
    fun savedIdsAreReplacedForTheKnownWatchesAndRebblesTokensDroppedAtLaunch() {
        val common = "libpebble3/src/commonMain/kotlin/io/rebble/libpebblecommon"
        val module = TrackedTree.file("$common/di/LibPebbleModule.kt").readText()
        assertTrue(
            Regex("""val knownWatches = get<Database>\(\)\.knownWatchDao\(\)\s*SavedWatchappIds\(\s*get\(\),\s*\{ knownWatches\.knownWatches\(\)\.map \{ it\.serial \} \}\) \{ createJSSettings\(get\(\), it\) \}""")
                .containsMatchIn(module),
            "libpebble3 no longer gives SavedWatchappIds the known watches' serials and the apps' localStorage",
        )
        val housekeeping = TrackedTree.file("$common/Housekeeping.kt").readText()
        assertTrue(
            Regex("""fun init\(\) \{\n(?: *//.*\n)* {8}libPebbleCoroutineScope\.launch \{ savedWatchappIds\.dropRebbleTimelineTokens\(lockerEntryDao\) }\n""")
                .containsMatchIn(housekeeping),
            "Housekeeping.init no longer drops the timeline tokens Rebble gave apps",
        )
    }

    @Test
    fun aStartWaitsForAResetApp() {
        val locker = TrackedTree.file("libpebble3/src/commonMain/kotlin/io/rebble/libpebblecommon/locker/Locker.kt")
            .readText().withoutLineComments()
        assertTrue(
            Regex("""withTimeout\(timeout\) \{\s*watchappSessionGate\.awaitAllowed\(id, identifier\.asString\)\s*lockerEntryDao\.dirtyRecordsForWatchInsert\(""")
                .containsMatchIn(locker),
            "waitUntilAppSyncedToWatch no longer waits for a reset app to be back",
        )
    }

    private val settingsScreen = "pebble/src/commonMain/kotlin/coredevices/pebble/ui/WatchSettingsScreen.kt"
    private val copyTokenItem =
        Regex("""basicSettingsActionItem\(\s*title = "Copy PKJS account token",(.*?)\n {16}\),""", RegexOption.DOT_MATCHES_ALL)

    /** What the debug item's text gets wrong; empty when it is a debug setting with no `show` but `{ true }`. */
    private fun copyTokenItemProblems(source: String): List<String> {
        val item = copyTokenItem.find(source)?.groupValues?.get(1)?.withoutLineComments()
            ?: return listOf("the debug settings no longer have the Copy PKJS account token item")
        return buildList {
            if (!Regex("""isDebugSetting\s*=\s*true""").containsMatchIn(item)) add("the item is no longer a debug setting")
            if (Regex("""\bshow\s*=(?!\s*\{\s*true\s*\}\s*,)""").containsMatchIn(item)) add("the item is shown under a condition")
        }
    }

    private fun copyTokenItemWith(show: String) = """
                basicSettingsActionItem(
                    title = "Copy PKJS account token",
                    action = { setShowCopyTokenDialog(true) },
                    ${show}isDebugSetting = true,
                ),
"""

    @Test
    fun theDebugCopyTokenItemShowsWithoutASignIn() {
        assertEquals(emptyList(), copyTokenItemProblems(TrackedTree.file(settingsScreen).readText()))
        for (shown in listOf("show = { true },\n                    ", "show = {\n    true\n},\n", "")) {
            assertEquals(emptyList(), copyTokenItemProblems(copyTokenItemWith(shown)), shown)
        }
        for (hidden in listOf("show = { loggedIn != null },\n", "show = signedIn,\n", "show = { true && loggedIn != null },\n", "show = ::signedIn,\n")) {
            assertEquals(listOf("the item is shown under a condition"), copyTokenItemProblems(copyTokenItemWith(hidden)), hidden)
        }
    }

    @Test
    fun theSecretsAreInTheBackedUpFilesDirectory() {
        val source = TrackedTree.file("$pkjs/HmacWatchappIds.kt").readText().withoutLineComments()
        assertTrue(
            Regex("""fun installWatchappIds\(context: Context\): WatchappIds = installWatchappIds\(context\s*\.\s*filesDir\)\n""").containsMatchIn(source) &&
                Regex("""WatchappIdSecret\(\s*File\(\s*filesDir\s*,\s*WATCHAPP_ID_SECRET_FILE\s*\)\s*\)\n""").containsMatchIn(source) &&
                Regex("""ResetAppSecrets\(\s*filesDir\s*\)\n""").containsMatchIn(source),
            "installWatchappIds no longer keeps its secrets in the files directory",
        )
        assertTrue(
            Regex("""override fun lasting\(app: Uuid\): Boolean = secretOf\(app\)\.isStored\(\)""").containsMatchIn(source),
            "installWatchappIds no longer says when an app's secret is not stored",
        )
        assertTrue(
            Regex("""const val WATCHAPP_ID_SECRET_FILE = "watchapp_id_secret"""").containsMatchIn(source),
            "the secret's file name changed, which gives every app new IDs",
        )
        assertTrue(
            "File(dir, \"\$WATCHAPP_ID_SECRET_FILE-\$app\")" in source,
            "the name of a reset app's secret file changed, which gives reset apps their old IDs again",
        )
        val watches = TrackedTree.file("$pkjs/InstalledWatchappData.kt").readText().withoutLineComments()
        assertTrue(
            "File(context.filesDir, \"watchapp_watches_to_clear\")" in watches,
            "the watches still to clear moved, which leaves them uncleared after an update",
        )
    }

    @Test
    fun aConnectedWatchIsClearedForResetApps() {
        val connector = TrackedTree.file("libpebble3/src/commonMain/kotlin/io/rebble/libpebblecommon/connection/TransportConnector.kt")
            .readText().withoutLineComments()
        assertTrue(
            Regex("""watchappWatchClearer\.init\(watchInfo\.platform\.watchType, watchInfo\.serial\)\s*companionAppLifecycleManager\.init\(""")
                .containsMatchIn(connector),
            "a connection no longer clears the watch for apps that were reset, or not before their sessions may start",
        )
        val module = TrackedTree.file("libpebble3/src/commonMain/kotlin/io/rebble/libpebblecommon/di/LibPebbleModule.kt")
            .readText().withoutLineComments()
        assertTrue(
            Regex("""knownWatches = \{ knownWatches\.knownWatches\(\)\.map \{ it\.transportIdentifier \}\.toSet\(\) \}""").containsMatchIn(module),
            "a reset no longer notes each known watch under the name its connection looks for",
        )
    }
}
