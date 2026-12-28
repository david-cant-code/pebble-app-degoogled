package com.anopticlabs.gravel

import coredevices.coreapp.TrackedTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Where watchapp IDs come from (DESIGN_NOTES, "Watchapp IDs"), checked as text: the binding and the debug item that
 * copies an account token are in upstream-owned files, and the tests that run the binding and read the secret's
 * directory need a phone.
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
    fun theSecretIsInTheBackedUpFilesDirectory() {
        val source = TrackedTree.file("$pkjs/HmacWatchappIds.kt").readText()
        assertTrue(
            Regex("""WatchappIdSecret\(\s*File\(\s*context\s*\.\s*filesDir\s*,\s*WATCHAPP_ID_SECRET_FILE\s*\)\s*\)""").containsMatchIn(source),
            "installWatchappIds no longer keeps its secret in the files directory",
        )
        assertTrue(
            Regex("""const val WATCHAPP_ID_SECRET_FILE = "watchapp_id_secret"""").containsMatchIn(source),
            "the secret's file name changed, which gives every app new IDs",
        )
    }
}
