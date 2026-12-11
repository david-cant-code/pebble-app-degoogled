package com.anopticlabs.gravel

import coredevices.coreapp.TrackedTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * MainActivity is upstream-owned. Checked as text, comment lines left out: onCreate and onNewIntent each end with the
 * lines [clearTails] pins and hold no return, and MainActivity declares no setIntent of its own; in handleIntent the
 * Recents refusal directly follows the lines that read the link, log it and null-check it, at the method's own level;
 * the file reads the link (`intent.data`, `dataString` or `getData()`) only there and calls each of the three link
 * handlers once, in handleIntent after the refusal; and MainActivity names no OAuthRedirectHandler.
 * IncomingLinkClearTest covers the behavior on a device.
 */
class IncomingLinkClearSentinelTest {
    private val activity = TrackedTree.file("composeApp/src/androidMain/kotlin/coredevices/coreapp/MainActivity.kt").readLines()
        .filterNot { it.trim().startsWith("//") }
        .joinToString("\n")

    // A member's text from its signature through the first line holding only a closing brace at member level.
    private fun body(signature: String): String {
        assertTrue(signature in activity, "MainActivity has no $signature")
        val after = activity.substringAfter(signature)
        val close = assertNotNull(Regex("""\n {4}\}(\n|$)""").find(after), "$signature has no closing brace")
        return after.substring(0, close.range.first + 6)
    }

    // Each method's last lines. A change upstream makes to them is read before the pin is updated.
    private val clearTails = mapOf(
        "override fun onCreate(savedInstanceState: Bundle?) {" to
            "        if (savedInstanceState == null) {\n            handleIntent(intent)\n        }\n        setIntent(null)\n    }",
        "override fun onNewIntent(intent: Intent) {" to "        handleIntent(intent)\n        setIntent(null)\n    }",
    )

    @Test
    fun onCreateAndOnNewIntentEndByClearingTheIntent() {
        for ((signature, tail) in clearTails) {
            val body = body(signature)
            assertTrue(body.trimEnd().endsWith("\n$tail"), "$signature no longer ends with the pinned clear")
            assertFalse(Regex("""\breturn\b""").containsMatchIn(body), "$signature can return before its clear")
        }
        assertFalse(Regex("""\bfun\s+setIntent\b""").containsMatchIn(activity), "MainActivity declares its own setIntent")
    }

    @Test
    fun aLinkReopenedFromRecentsIsRefusedBeforeTheThreeLinkHandlers() {
        val signature = "private fun handleIntent(intent: Intent) {"
        val body = body(signature)
        val bodyStart = activity.indexOf(signature) + signature.length
        val refusal = assertNotNull(
            Regex(
                """\n {8}val uri = intent\.data\?\.toKmpUriOrNull\(\)\n {8}logger\.d \{[^\n]*\}\n {8}uri \?: return""" +
                    """\n {8}if \(intent\.flags and Intent\.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0\) \{""" +
                    """\s*(logger\.d \{[^}]*\}\s*)?return\s*\}""",
            ).find(body),
            "handleIntent's Recents refusal no longer directly follows the link's read, log line and null check",
        )
        val reads = Regex("""(\bintent|\bgetIntent\(\))\.(data|dataString|getData\(\))""").findAll(activity).count()
        assertEquals(1, reads, "MainActivity reads the link $reads times")
        val calls = Regex(
            """\b(pebbleDeepLinkHandler|coreDeepLinkHandler)\s*(\.|::)\s*handle\b|\bexperimentalDevices\s*(\.|::)\s*handleDeepLink\b""",
        ).findAll(activity).toList()
        assertEquals(3, calls.size, "MainActivity calls the link handlers ${calls.size} times")
        val after = bodyStart + refusal.range.last until bodyStart + body.length
        calls.forEach { assertTrue(it.range.first in after, "${it.value} is called outside handleIntent's code after the refusal") }
    }

    @Test
    fun mainActivityNamesNoOAuthRedirectHandler() {
        assertFalse("OAuthRedirectHandler" in activity, "MainActivity names OAuthRedirectHandler")
        assertFalse("handleOAuthRedirect" in activity, "MainActivity calls handleOAuthRedirect")
    }
}
