package com.anopticlabs.gravel

import coredevices.coreapp.TrackedTree
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Rebble dictation stays unplugged, checked as source text over the code lines of tracked Kotlin in every non-test
 * source set outside iosApp and the engine submodules: no code outside the two Rebble speech classes names them,
 * their own files declare nothing at the top level but their class and private declarations and use no Koin, the
 * router's Rebble leg is NullTranscriptionProvider, and `CommonAppDelegate.init()` moves stored Rebble modes before
 * the model migration. A class reached by reflection, or a file git does not track yet, is not covered.
 */
class RebbleSpeechSentinelTest {

    private val sources by lazy {
        TrackedTree.files
            .filter { it.endsWith(".kt") && !it.startsWith("iosApp/") }
            .filter { path -> TrackedTree.submodulePaths.none { path.startsWith("$it/") } }
            .filter { path -> sourceSet(path)?.let { !it.endsWith("Test") && it != "test" } == true }
    }

    private fun sourceSet(path: String): String? =
        Regex("""(?:^|/)src/([^/]+)/""").find(path)?.groupValues?.get(1)

    private fun codeLines(path: String): List<IndexedValue<String>> =
        TrackedTree.file(path).readLines().withIndex().filterNot { (_, line) ->
            val code = line.trim()
            code.startsWith("//") || code.startsWith("/*") || code.startsWith("*/") || code.startsWith("* ") || code == "*"
        }

    @Test
    fun noOtherCodeNamesTheRebbleSpeechClasses() {
        assertTrue(WATCH_MODULE in sources, "the source list misses watchModule.kt")
        assertTrue(DEBUG_SOURCE in sources, "the source list misses the debug source set")
        val hits = sources.filter { it !in OWN_FILES.keys }.flatMap { path ->
            codeLines(path).filter { (_, line) -> USES.containsMatchIn(line) }.map { (i, line) -> "$path:${i + 1}: ${line.trim()}" }
        }
        assertEquals(emptyList(), hits)
    }

    @Test
    fun theRebbleSpeechFilesDeclareOnlyTheirClassesAndUseNoKoin() {
        for ((path, declaration) in OWN_FILES) {
            assertTrue(path in sources, "$path is gone")
            val code = codeLines(path).map { it.value }
            assertTrue(code.any { it.startsWith(declaration) }, "$path no longer declares $declaration")
            val exposed = code.filter { line ->
                line.isNotBlank() && !line.first().isWhitespace() && !line.startsWith(declaration) &&
                    COLUMN_ZERO.none { it.containsMatchIn(line) }
            }
            assertEquals(emptyList(), exposed, "$path declares more than its class outside it")
            assertEquals(emptyList(), code.filter { "org.koin" in it || Regex("""\bmodule\s*\{""").containsMatchIn(it) }, path)
        }
    }

    @Test
    fun theRoutersRebbleLegIsTheNullProvider() {
        val module = codeLines(WATCH_MODULE).joinToString("\n") { it.value }
        assertTrue(Regex("""STTRouter\(.{0,400}?\brebble = NullTranscriptionProvider\(\),""", RegexOption.DOT_MATCHES_ALL).containsMatchIn(module))
    }

    @Test
    fun launchMovesRebbleModesBeforeTheModelMigration() {
        val delegate = codeLines("composeApp/src/commonMain/kotlin/coredevices/coreapp/CommonAppDelegate.kt").joinToString("\n") { it.value }
        val init = delegate.substringAfter("    fun init() {", "").substringBefore("\n    }\n")
        // Eight spaces: a statement of init() itself, not of a block it launches.
        val move = init.indexOf("\n        if (moveRebbleSpeechModesToLocal(settings, coreConfigHolder)) {")
        val sweep = init.indexOf("\n        initLocalSttModels()")
        assertTrue(move >= 0, "init() no longer moves stored Rebble modes")
        assertTrue(sweep > move, "init() runs the model migration before moving stored Rebble modes")
    }

    private companion object {
        const val WATCH_MODULE = "pebble/src/commonMain/kotlin/coredevices/pebble/watchModule.kt"
        const val DEBUG_SOURCE = "androidApp/src/debug/kotlin/coredevices/coreapp/debug/SttDebugReceiver.kt"
        val OWN_FILES = mapOf(
            "pebble/src/commonMain/kotlin/coredevices/pebble/services/RebbleAsrService.kt" to "class RebbleAsrService(",
            "pebble/src/commonMain/kotlin/coredevices/pebble/services/RebbleAsrTranscription.kt" to "class RebbleAsrTranscription(",
        )
        val USES = Regex("""\bRebbleAsr(Service|Transcription)\b""")
        // What may start a line in the two Rebble files besides their class: anything else exposes a declaration.
        val COLUMN_ZERO = listOf(
            Regex("""^(package|import) """),
            Regex("""^@[\w.:]+(\([^)]*\))?\s*$"""),
            Regex("""^[})]"""),
            Regex("""^private """),
        )
    }
}
