package com.anopticlabs.gravel

import coredevices.coreapp.TrackedTree

/** Tracked Kotlin in every non-test source set outside iosApp and the engine submodules, for the source sentinels. */
internal object MainKotlin {
    val files: List<String> by lazy {
        TrackedTree.files
            .filter { it.endsWith(".kt") && !it.startsWith("iosApp/") }
            .filter { path -> TrackedTree.submodulePaths.none { path.startsWith("$it/") } }
            .filter { path -> sourceSet(path)?.let { !it.endsWith("Test") && it != "test" } == true }
    }

    private fun sourceSet(path: String): String? =
        Regex("""(?:^|/)src/([^/]+)/""").find(path)?.groupValues?.get(1)

    /**
     * The file's lines with their indexes: a line starting with `//`, `* ` or a lone `*` is dropped, a line starting with
     * a block comment's opener or closer keeps only what follows the first closer on it, trimmed, and any other line is
     * kept whole, comments inside it included.
     */
    fun codeLines(path: String): List<IndexedValue<String>> =
        TrackedTree.file(path).readLines().withIndex().mapNotNull { (i, line) ->
            val code = line.trim()
            val kept = when {
                code.startsWith("/*") || code.startsWith("*/") -> code.substringAfter("*/", "").trimStart()
                code.startsWith("//") || code.startsWith("* ") || code == "*" -> ""
                else -> line
            }
            if (kept.isBlank()) null else IndexedValue(i, kept)
        }
}
