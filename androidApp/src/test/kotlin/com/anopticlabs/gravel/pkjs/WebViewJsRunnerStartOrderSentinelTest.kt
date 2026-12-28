package com.anopticlabs.gravel.pkjs

import coredevices.coreapp.TrackedTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Source sentinel for the statement order in `WebViewJsRunner.start()`: the `shouldRunPkjs` gate's
 * return, then the proxy override, then the app load, with the swap of the app's saved IDs and the
 * clear of what the WebView kept above that load. A device test cannot read the override back:
 * ProxyController has no getter for it (androidx.webkit 1.16.0, ProxyController). Also the gate's
 * inputs and the generic browser string of the session's WebView, which otherwise only device tests
 * check.
 *
 * The checks match text inside `start()`, for the browser string in the whole file, with line comments
 * removed, and take a statement of `start()`'s own block by its indentation. Text inside a block
 * comment would satisfy them.
 */
class WebViewJsRunnerStartOrderSentinelTest {

    private val source by lazy {
        TrackedTree.file("libpebble3/src/androidMain/kotlin/io/rebble/libpebblecommon/js/WebViewJsRunner.kt").readText()
    }

    private val startBody = Regex("""override suspend fun start\(\) \{\n(.*?)\n    \}""", RegexOption.DOT_MATCHES_ALL)
    private val gate = Regex("""(?m)^ {8}if \(!shouldRunPkjs\(""")
    private val gateInputs =
        Regex("""(?m)^ {8}if \(!shouldRunPkjs\(\s*hasPkjs\s*=\s*true\s*,\s*networkAllowed\s*,\s*networkDenyEnforcement\s*,\s*switchOn\s*,?\s*\)\)""")
    private val switchRead =
        Regex("""(?m)^ {8}val switchOn = libPebble\s*\.\s*config\s*\.\s*value\s*\.\s*watchConfig\s*\.\s*deniedPkjsWithoutPrimaryLayer\s*$""")
    private val gateReturn = Regex("""(?m)^ {12}return\s*$""")
    private val proxyOverride = Regex("""(?m)^ {8}applyNetworkProxy\(networkAllowed\)\s*$""")
    private val appLoad = Regex("""(?m)^ {8}loadApp\(""")

    private val idSwap = Regex(
        """(?m)^ {8}savedWatchappIds\.updateForSession\(lockerEntry, appInfo\.uuid, device\.watchInfo\.serial, watchToken\)\s*$""",
    )
    private val sessionToken = Regex("""(?m)^ {8}val watchToken = withContext\(Dispatchers\.IO\) \{ publicJsInterface\.getWatchToken\(\) }\s*$""")

    private val browserDataClear =
        Regex("""(?m)^ {8}if \(!WatchappBrowserData\.clearBeforeSession\(\)\) \{\n[^\n]*\n {12}return\n {8}\}$""")

    private val genericString = Regex("""webView = WebView\(context\)\.also \{\n(?: {12}[^\n]*\n)*? {12}it\.useGenericUserAgent\(\)\n""")

    private val otherGateInputs = "start()'s gate no longer decides from the grant and the switch start() read, and the app's enforcement"
    private val noSwitchRead = "start() no longer reads the switch from the live config above its gate"
    private val noOverride = "start() no longer applies the proxy override for the grant it read, as a statement of its own"
    private val overrideAboveGate = "start() applies the proxy override above the gate that can refuse the session"
    private val noIdSwap = "start() no longer swaps the app's saved IDs for the session's, as a statement of its own above the app load"
    private val noBrowserDataClear =
        "start() no longer clears what the WebView kept above the app load, or loads when that did not finish"
    private val noGenericString = "the session's WebView no longer gets the generic browser string and client hints"
    private val loadBeforeOverride = "start() loads the app before the proxy override is applied"

    /** The message of every check that [text] fails. */
    private fun problems(text: String): List<String> {
        val code = text.lines().joinToString("\n") { it.substringBefore("//") }
        val body = startBody.find(code)?.groupValues?.get(1)
            ?: return listOf("WebViewJsRunner no longer overrides start()")
        val gateHead = gate.find(body)
        val refusal = gateHead?.let { gateReturn.find(body, it.range.last) }
            ?: return listOf("start() no longer returns from a shouldRunPkjs gate")
        val override = proxyOverride.find(body) ?: return listOf(noOverride)
        val load = appLoad.find(body) ?: return listOf("start() no longer loads the app")
        return buildList {
            if (gateInputs.find(body)?.range?.first != gateHead.range.first) add(otherGateInputs)
            if ((switchRead.find(body)?.range?.first ?: Int.MAX_VALUE) > gateHead.range.first) add(noSwitchRead)
            if (override.range.first < refusal.range.first) add(overrideAboveGate)
            if (load.range.first < override.range.first) add(loadBeforeOverride)
            val swap = idSwap.find(body)
            if (swap == null || swap.range.first > load.range.first || !sessionToken.containsMatchIn(body)) add(noIdSwap)
            if ((browserDataClear.find(body)?.range?.first ?: Int.MAX_VALUE) > load.range.first) add(noBrowserDataClear)
            if (!genericString.containsMatchIn(code)) add(noGenericString)
        }
    }

    @Test
    fun startAppliesTheProxyOverrideBetweenTheGateAndTheLoad() {
        assertEquals(emptyList(), problems(source))
    }

    private fun String.edited(old: String, new: String): String {
        assertTrue(contains(old), "the runner no longer holds the text this edit replaces: $old")
        return replaceFirst(old, new)
    }

    @Test
    fun knownBadEditsAreNoticed() {
        val override = "        applyNetworkProxy(networkAllowed)\n"
        val gateHead = "        if (!shouldRunPkjs("
        val load = "        loadApp(jsPath.toString())\n"
        val switchArgument = "networkDenyEnforcement, switchOn))"
        val swap = "        savedWatchappIds.updateForSession(lockerEntry, appInfo.uuid, device.watchInfo.serial, watchToken)\n"
        val clear = "        if (!WatchappBrowserData.clearBeforeSession()) {\n"
        val browserString = "            it.useGenericUserAgent()\n"
        val edits: Map<String, Pair<String, (String) -> String>> = mapOf(
            "the override is applied above the gate again" to
                (overrideAboveGate to { it.edited(override, "").edited(gateHead, override + gateHead) }),
            "the app loads before the override is applied" to
                (loadBeforeOverride to { it.edited(load, "").edited(override, load + override) }),
            "the override is launched and not awaited" to
                (noOverride to { it.edited(override, "        scope.launch { applyNetworkProxy(networkAllowed) }\n") }),
            "the gate ignores the switch" to
                (otherGateInputs to { it.edited(switchArgument, "networkDenyEnforcement, true))") }),
            "the gate treats the primary layer as active" to
                (otherGateInputs to { it.edited(switchArgument, "FixedNetworkDenyEnforcement(true), switchOn))") }),
            "the saved IDs are swapped after the load" to (noIdSwap to { it.edited(swap, "").edited(load, load + swap) }),
            "the saved IDs are swapped in the background" to
                (noIdSwap to { it.edited(swap, "        scope.launch { ${swap.trim()} }\n") }),
            "the swap gets another token than the session" to
                (noIdSwap to { it.edited("val watchToken = withContext(Dispatchers.IO) { publicJsInterface.getWatchToken() }", "val watchToken = \"\"") }),
            "the WebView's data is cleared after the load" to (noBrowserDataClear to { source ->
                val block = source.substring(source.indexOf(clear)).substringBefore("        }\n") + "        }\n"
                source.edited(block, "").edited(load, load + block)
            }),
            "the WebView's data is not cleared" to (noBrowserDataClear to { it.edited(clear, "        if (false) {\n") }),
            "a clear that did not finish is ignored" to
                (noBrowserDataClear to { it.edited("was not cleared\" }\n            return\n", "was not cleared\" }\n") }),
            "the WebView keeps its own browser string" to (noGenericString to { it.edited(browserString, "") }),
            "the generic browser string is commented out" to
                (noGenericString to { it.edited(browserString, "            // it.useGenericUserAgent()\n") }),
            "the switch is a constant" to
                (noSwitchRead to { it.edited("val switchOn = libPebble.config.value.watchConfig.deniedPkjsWithoutPrimaryLayer", "val switchOn = true") }),
        )
        for ((name, case) in edits) {
            val (expected, edit) = case
            assertEquals(listOf(expected), problems(edit(source)), name)
        }
    }
}
