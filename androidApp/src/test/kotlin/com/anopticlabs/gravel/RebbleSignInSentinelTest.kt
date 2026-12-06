package com.anopticlabs.gravel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Rebble sign-in stays unplugged, checked as source text over the code lines of [MainKotlin.files]: no code names
 * `RealPebbleAccount` or `RealBootConfigProvider` but their own class declarations, their files use no Koin,
 * `watchModule` binds the signed-out account and the empty boot config, no code names Rebble's sign-in page but the
 * `REBBLE_LOGIN_URI` declaration, `handle()` refuses Gravel's hosts inside its `pebble://` branch before dispatching
 * one, the log lines in MainActivity, CoreDeepLinkHandler and AppNavHost interpolate no bare `uri` or `route`
 * (but AppNavHost's typed-route warning), and `CommonAppDelegate.init()` calls `removeRebbleSignIn` with `emptyLogCopies`.
 * A class reached by reflection, or a file git does not track yet, is not covered.
 */
class RebbleSignInSentinelTest {

    private fun code(path: String) = MainKotlin.codeLines(path).joinToString("\n") { it.value }

    private fun hits(pattern: Regex, allowed: (path: String, line: String) -> Boolean) = MainKotlin.files.flatMap { path ->
        MainKotlin.codeLines(path)
            .filter { (_, line) -> pattern.containsMatchIn(line) && !allowed(path, line.trim()) }
            .map { (i, line) -> "$path:${i + 1}: ${line.trim()}" }
    }

    @Test
    fun noOtherCodeNamesTheRealAccountClasses() {
        assertTrue(WATCH_MODULE in MainKotlin.files, "the source list misses watchModule.kt")
        val found = hits(Regex("""\bReal(PebbleAccount|BootConfigProvider)\b""")) { path, line ->
            ACCOUNT_FILES[path]?.let { line.startsWith(it) } == true
        }
        assertEquals(emptyList(), found)
    }

    @Test
    fun theAccountFilesUseNoKoin() {
        for (path in ACCOUNT_FILES.keys) {
            assertTrue(path in MainKotlin.files, "$path is gone")
            val koin = MainKotlin.codeLines(path).map { it.value }.filter { "org.koin" in it || Regex("""\bmodule\s*\{""").containsMatchIn(it) }
            assertEquals(emptyList(), koin, path)
        }
    }

    @Test
    fun theWatchModuleBindsTheSignedOutAccountAndNoBootConfig() {
        val module = code(WATCH_MODULE)
        assertTrue("single<PebbleAccount> { SignedOutPebbleAccount }" in module)
        assertTrue("single<BootConfigProvider> { NoBootConfig }" in module)
    }

    @Test
    fun noOtherCodeNamesRebblesSignInPage() {
        val found = hits(Regex("""\bREBBLE_LOGIN_URI\b|boot\.rebble\.io""")) { path, line ->
            path == LOCKER_SCREEN && line == """const val REBBLE_LOGIN_URI = "https://boot.rebble.io""""
        }
        assertEquals(emptyList(), found)
    }

    @Test
    fun theDeepLinkHandlerRefusesBeforeItDispatches() {
        val handle = code(DEEP_LINK_HANDLER).substringAfter("    override fun handle(uri: Uri?): Boolean {", "").substringBefore("\n    }\n")
        val branch = handle.indexOf("uri.scheme == \"pebble\" -> {")
        val refusal = handle.indexOf("if (refusedByGravel(uri.host)) return false")
        val dispatch = handle.indexOf("when (uri.host) {")
        assertTrue(branch >= 0, "handle() lost its pebble:// branch")
        assertTrue(refusal > branch, "handle() no longer asks refusedByGravel in its pebble:// branch")
        assertTrue(dispatch > refusal, "handle() dispatches a pebble:// host before refusing")
    }

    @Test
    fun incomingLinksAreLoggedByHostOnly() {
        for (path in LINK_LOGGERS) {
            assertTrue(path in MainKotlin.files, "$path is gone")
            val raw = MainKotlin.codeLines(path).map { it.value.trim() }.filter { line ->
                Regex("""\$(\{\s*)?(uri|route)\b""").containsMatchIn(line) && line != TYPED_ROUTE_WARNING
            }
            assertEquals(emptyList(), raw, path)
        }
        val navHost = MainKotlin.codeLines(NAV_HOST).map { it.value.trim() }
        val warning = navHost.indexOf(TYPED_ROUTE_WARNING)
        assertTrue(warning > 0 && navHost[warning - 1].startsWith("if (route is NavUri) logger.w {"), "a link's warning carries its exception")
    }

    @Test
    fun launchRemovesSignInDataWithTheLogCopies() {
        val init = code(DELEGATE).substringAfter("    fun init() {", "").substringBefore("\n    }\n")
        val call = Regex("""removeRebbleSignIn\(settings, beforeDeleting = \{ rebbleAccountNotice\.owe\(signIn = true\) }\) \{\s*emptyLogCopies\(fileLogWriter\) \{ getTempFilePath\(appContext, "bug-report-\.zip", "bugreports"\)\.parent!! }\s*}""")
        assertTrue(call.containsMatchIn(init), "init() no longer removes stored sign-in data with the log copies")
    }

    private companion object {
        const val WATCH_MODULE = "pebble/src/commonMain/kotlin/coredevices/pebble/watchModule.kt"
        const val LOCKER_SCREEN = "pebble/src/commonMain/kotlin/coredevices/pebble/ui/LockerScreen.kt"
        const val DEEP_LINK_HANDLER = "pebble/src/commonMain/kotlin/coredevices/pebble/PebbleDeepLinkHandler.kt"
        const val DELEGATE = "composeApp/src/commonMain/kotlin/coredevices/coreapp/CommonAppDelegate.kt"
        const val NAV_HOST = "composeApp/src/commonMain/kotlin/coredevices/coreapp/ui/navigation/AppNavHost.kt"
        const val TYPED_ROUTE_WARNING = """else logger.w(e) { "Failed to navigate to ${'$'}route" }"""
        val ACCOUNT_FILES = mapOf(
            "pebble/src/commonMain/kotlin/coredevices/pebble/account/PebbleAccount.kt" to "class RealPebbleAccount(",
            "pebble/src/commonMain/kotlin/coredevices/pebble/account/BootConfig.kt" to "class RealBootConfigProvider(",
        )
        val LINK_LOGGERS = listOf(
            "composeApp/src/androidMain/kotlin/coredevices/coreapp/MainActivity.kt",
            "composeApp/src/commonMain/kotlin/coredevices/coreapp/ui/navigation/CoreDeepLinkHandler.kt",
            NAV_HOST,
        )
    }
}
