package com.anopticlabs.gravel.pkjs

import coredevices.coreapp.TrackedTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Source sentinel for how the settings screen uses WatchappBrowserData: it reports when it opens and
 * closes, loads its page after the clear and for the page's own app, and gives it the settings profile and
 * the generic browser string.
 * WatchappBrowserDataTest and WatchappUserAgentTest check what those calls do on a device, without the screen.
 *
 * The checks leave out lines that start with //. Text in a block comment, or in a comment after code, would satisfy them.
 */
class SettingsPageBrowserDataSentinelTest {

    private val common = "pebble/src/commonMain/kotlin/coredevices/pebble/ui/WatchappSettingsScreen.kt"
    private val android = "pebble/src/androidMain/kotlin/coredevices/pebble/ui/WatchappSettingsScreen.android.kt"
    private val sources by lazy { listOf(common, android).associateWith { TrackedTree.file(it).readText() } }

    private class Check(val file: String, val problem: String, val pattern: Regex, val badEdit: Pair<String, String>)

    private fun delegation(suspending: String, name: String, parameter: String, argument: String, type: String = "") = Check(
        android,
        "$name no longer calls WatchappBrowserData",
        Regex.fromLiteral("internal actual ${suspending}fun $name($parameter)$type = WatchappBrowserData.$name($argument)"),
        "= WatchappBrowserData.$name($argument)" to "= Unit",
    )

    private val checks = listOf(
        Check(
            common, "the screen no longer reports that it opened and closed, with its pages",
            Regex("""DisposableEffect\(Unit\) \{\s*settingsScreenOpened\(\)\s*onDispose \{ settingsScreenClosed\(pages\) \}\s*\}"""),
            "settingsScreenClosed(pages)" to "settingsScreenClosed(emptyList())",
        ),
        Check(
            common, "the screen no longer keeps each page it makes",
            Regex("""factory = \{ webViewFactory\(it, uuid\)\.also\(pages::add\) \}"""),
            ".also(pages::add)" to "",
        ),
        Check(
            common, "the screen no longer clears before it marks the clear as done",
            Regex("""if \(clearEarlierSettingsPages\(\)\) earlierPagesCleared = true else coreNav\.goBack\(\)"""),
            "if (clearEarlierSettingsPages()) earlierPagesCleared = true else coreNav.goBack()" to "earlierPagesCleared = true",
        ),
        Check(
            common, "the page can load before the clear is done, or without the page's session",
            Regex("""pageSession\?\.uuid\?\.takeIf \{ earlierPagesCleared \}\?\.let \{ uuid ->\s*WebView\("""),
            "?.takeIf { earlierPagesCleared }" to "",
        ),
        Check(
            common, "the page's session is no longer looked up for the app its URL came with",
            Regex("""val pageApp = cached\?\.first\n[\s\S]*\{ SettingsPageSession\(libPebble\.watches, watchIdentifier, pageApp\) \}"""),
            "watchIdentifier, pageApp)" to "watchIdentifier, null)",
        ),
        Check(
            common, "the screen starts without the running session, so it closes at once",
            Regex("""val pageSession by session\.changes\.collectAsState\(session\.current\)"""),
            "collectAsState(session.current)" to "collectAsState(null)",
        ),
        Check(
            common, "the screen no longer closes without the page's session",
            Regex("""val sessionGone = pageSession == null\s*LaunchedEffect\(sessionGone\) \{\s*if \(sessionGone\) \{[^}]*\}[^}]*coreNav\.goBack\(\)"""),
            "if (sessionGone) {" to "if (false) {",
        ),
        Check(
            common, "a page's result no longer goes to the page's session alone",
            Regex("""\bpageSession\?\.triggerOnWebviewClosed\(data\)"""),
            "pageSession?.triggerOnWebviewClosed(data)" to "anySession?.triggerOnWebviewClosed(data)",
        ),
        Check(
            android, "the page's view no longer gets the settings profile before anything else",
            Regex("""defaultWebViewFactory\(params\)\.apply \{\s*WatchappBrowserData\.useSettingsProfile\(this\)\n"""),
            "    WatchappBrowserData.useSettingsProfile(this)\n" to "",
        ),
        Check(
            android, "the page's view no longer gets the generic browser string and client hints",
            Regex("""defaultWebViewFactory\(params\)\.apply \{\n(?: {4}[^\n]*\n)*? {4}useGenericUserAgent\(\)\n"""),
            "    useGenericUserAgent()\n" to "",
        ),
        Check(
            common, "the library no longer gets the generic browser string, which it sets on the view last",
            Regex("""val userAgent = rememberSettingsPageUserAgent\(\)\s*val state = rememberWebViewState\(url\) \{\s*customUserAgentString = userAgent\n"""),
            "customUserAgentString = userAgent" to "customUserAgentString = null",
        ),
        Check(
            android, "the settings page's browser string is no longer the generic one",
            Regex("""fun rememberSettingsPageUserAgent\(\): String\? \{\s*val context = LocalContext\.current\s*return remember \{ genericUserAgent\(context\) \}"""),
            "genericUserAgent(context)" to "null",
        ),
        delegation("", "settingsScreenOpened", "", ""),
        delegation("suspend ", "clearEarlierSettingsPages", "", "", ": Boolean"),
        delegation("", "settingsScreenClosed", "pages: List<NativeWebView>", "pages"),
    )

    private fun problems(sources: Map<String, String>): List<String> {
        val code = sources.mapValues { (_, text) -> text.lines().filterNot { it.trim().startsWith("//") }.joinToString("\n") }
        return checks.filterNot { it.pattern.containsMatchIn(code.getValue(it.file)) }.map { it.problem }
    }

    @Test
    fun theScreenClearsAroundItsPage() {
        assertEquals(emptyList(), problems(sources))
    }

    @Test
    fun knownBadEditsAreNoticed() {
        for (check in checks) {
            val (old, new) = check.badEdit
            val source = sources.getValue(check.file)
            assertTrue(old in source, "the source no longer holds the text this edit replaces: $old")
            val edited = source.replaceFirst(old, new)
            assertEquals(listOf(check.problem), problems(sources + (check.file to edited)))
            val oldText = source.lines().joinToString("\n") { "// $it" }
            assertEquals(listOf(check.problem), problems(sources + (check.file to "$edited\n$oldText")), "with the old text in line comments")
        }
    }
}
