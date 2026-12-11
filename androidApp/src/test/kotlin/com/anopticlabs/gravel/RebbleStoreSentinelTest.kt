package com.anopticlabs.gravel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The built-in Rebble App Store's wiring, checked as source text over the code lines of [MainKotlin.files].
 * `CoreDatabase` is built with `ResetBuiltInRebbleStore`: the name `getCoreRoomDatabase` appears only in its declaration
 * and in `utilModule`'s import and the call there that hands it the callback; it adds the callbacks it is given and
 * builds through `getCoreDatabaseBuilder`; and `getCoreDatabaseBuilder` or `databaseBuilder<CoreDatabase>` appears twice
 * in each of `CoreDatabase.kt` and the two platform files. A builder reached under another spelling, or behind a new
 * helper in those files, is not covered. Also: the Delete button asks `canBeDeleted()`; Rebble's store search index is
 * named only in the built-in store list; the store's client, the PBW download, the image loader and the app root carry
 * their Rebble App Store checks; DESIGN_NOTES (Rebble services) names the tests that run what the checks do; of the
 * `keywords = "..."` lines in WatchSettingsScreen.kt, only Configure Appstore Sources' names Rebble.
 */
class RebbleStoreSentinelTest {

    private fun countsByFile(found: List<String>) = found.groupingBy { it.substringBefore(": ") }.eachCount()

    private fun hits(pattern: Regex) = MainKotlin.files.flatMap { path ->
        MainKotlin.codeLines(path)
            .map { it.value.trim() }
            .filter { pattern.containsMatchIn(it) }
            .map { "$path: $it" }
    }

    @Test
    fun coreDatabaseIsBuiltOnlyWithTheRebbleStoreReset() {
        val found = hits(Regex("""\bgetCoreRoomDatabase\b"""))
        assertEquals(mapOf(UTIL_MODULE to 2, CORE_DATABASE to 1), countsByFile(found))
        assertTrue(found.any { it.startsWith("$UTIL_MODULE: ") && UTIL_MODULE_CALL in it }, "utilModule no longer hands it the callback")
        assertTrue("$CORE_DATABASE: $DECLARATION" in found, "getCoreRoomDatabase's declaration changed")
    }

    @Test
    fun getCoreRoomDatabaseAddsTheCallbacksItIsGiven() {
        val code = MainKotlin.codeLines(CORE_DATABASE).joinToString("\n") { it.value }
        val body = code.substringAfter(DECLARATION, "").substringBefore("\n}")
        assertTrue(".apply { callbacks.forEach(::addCallback) }" in body, "getCoreRoomDatabase no longer adds its callbacks")
        assertTrue("return getCoreDatabaseBuilder(ctx)" in body, "getCoreRoomDatabase no longer builds through getCoreDatabaseBuilder")
    }

    @Test
    fun theBuilderNamesAppearTwiceInEachDatabaseFile() {
        val found = hits(Regex("""\bgetCoreDatabaseBuilder\b|\bdatabaseBuilder<CoreDatabase>"""))
        assertEquals(mapOf(CORE_DATABASE to 2, ANDROID_ACTUAL to 2, IOS_ACTUAL to 2), countsByFile(found))
    }

    @Test
    fun theDeleteButtonAsksCanBeDeleted() {
        val lines = MainKotlin.codeLines(SETTINGS_SCREEN).map { it.value.trim() }
        assertTrue("if (source.canBeDeleted()) {" in lines, "the Delete button no longer asks canBeDeleted()")
        assertEquals(emptyList(), lines.filter { "isRebbleFeed" in it })
    }

    @Test
    fun rebblesStoreSearchIndexIsNamedOnlyInTheBuiltInStoreList() {
        val found = hits(Regex("""7683OW76EQ|rebble-appstore-production"""))
        assertEquals(mapOf(APPSTORE_SOURCES to 2), countsByFile(found))
    }

    @Test
    fun theBuiltInRebbleStoresClientRefusesWhileItIsOff() {
        assertTrue(STORE_CLIENT_CHECK in MainKotlin.codeLines(APPSTORE_SERVICE).map { it.value.trim() })
    }

    @Test
    fun libpebble3GetsTheAppsDownloadGateAndAsksItBeforeDownloading() {
        assertTrue(WATCH_MODULE_GATE in MainKotlin.codeLines(WATCH_MODULE).map { it.value.trim() })
        assertTrue(UTIL_MODULE_GATE in MainKotlin.codeLines(UTIL_MODULE).map { it.value.trim() })
        val cache = MainKotlin.codeLines(LOCKER).joinToString("\n") { it.value }
            .substringAfter("class StaticLockerPBWCache(", "").substringBefore("\nabstract class LockerPBWCache")
        val asked = cache.indexOf("if (!downloadGate.mayDownload(pbwUrl, appId, title)) {")
        val fetched = cache.indexOf("pbwClient.prepareGet(pbwUrl) { attributes.put(PbwRequestApp, appId to title) }")
        assertTrue(asked >= 0, "the download no longer asks the gate")
        assertTrue(asked < fetched, "the download fetches before asking the gate, or not through pbwClient")
        assertTrue(PBW_CLIENT in cache, "pbwClient no longer asks the gate at each redirect")
        assertEquals(1, Regex("""\.(get|prepareGet)\(""").findAll(cache).count(), "StaticLockerPBWCache downloads by another call")
    }

    @Test
    fun theBuiltInRebbleStoresSearchAsksTheSwitch() {
        val lines = MainKotlin.codeLines(APPSTORE_SERVICE).map { it.value.trim() }
        assertEquals(2, lines.count { it.startsWith("if (searchRefused()) return") })
    }

    @Test
    fun theImageLoaderAndTheAppRootCarryTheirChecks() {
        val loader = MainKotlin.codeLines(MAIN_APPLICATION).map { it.value.trim() }
        assertTrue("add(RebbleImageGate(get()))" in loader)
        assertTrue("add(KtorNetworkFetcherFactory(httpClient = { HttpClient { install(refuseRebblePictureHops(get())) } }))" in loader)
        assertTrue("RebbleDownloadNoticeDialog()" in MainKotlin.codeLines(APP_ROOT).map { it.value.trim() })
    }

    @Test
    fun searchingSettingsForRebbleFindsConfigureAppstoreSources() {
        val lines = MainKotlin.codeLines(WATCH_SETTINGS).map { it.value.trim() }
        val rebble = lines.withIndex().filter { (_, line) -> line.startsWith("keywords = \"") && "rebble" in line.lowercase() }
        assertEquals(listOf("keywords = \"rebble\","), rebble.map { it.value })
        assertEquals("title = \"Configure Appstore Sources\",", lines[rebble.single().index - 1])
    }

    private companion object {
        const val WATCH_SETTINGS = "pebble/src/commonMain/kotlin/coredevices/pebble/ui/WatchSettingsScreen.kt"
        const val UTIL_MODULE = "composeApp/src/commonMain/kotlin/coredevices/coreapp/di/utilModule.kt"
        const val CORE_DATABASE = "util/src/commonMain/kotlin/coredevices/database/CoreDatabase.kt"
        const val ANDROID_ACTUAL = "util/src/androidMain/kotlin/coredevices/database/CoreDatabase.android.kt"
        const val IOS_ACTUAL = "util/src/iosMain/kotlin/coredevices/database/CoreDatabase.ios.kt"
        const val UTIL_MODULE_CALL = "getCoreRoomDatabase(get(), callbacks = listOf(ResetBuiltInRebbleStore(get())))"
        const val SETTINGS_SCREEN = "pebble/src/commonMain/kotlin/coredevices/pebble/ui/AppstoreSettingsScreen.kt"
        const val APPSTORE_SOURCES = "pebble/src/commonMain/kotlin/coredevices/pebble/services/AppstoreSources.kt"
        const val APPSTORE_SERVICE = "pebble/src/commonMain/kotlin/coredevices/pebble/services/AppstoreService.kt"
        const val STORE_CLIENT_CHECK = "if (source.isBuiltInRebbleStore()) install(refuseWhileRebbleStoreOff(rebbleStoreSwitch))"
        const val WATCH_MODULE = "pebble/src/commonMain/kotlin/coredevices/pebble/watchModule.kt"
        const val WATCH_MODULE_GATE = "pbwDownloadGate = get(),"
        const val PBW_CLIENT = "private val pbwClient by lazy { httpClient.config { install(askGateOnEveryHop(downloadGate)) } }"
        const val UTIL_MODULE_GATE = "single<PbwDownloadGate> { RebbleStoreDownloadGate(get(), get()) }"
        const val LOCKER = "libpebble3/src/commonMain/kotlin/io/rebble/libpebblecommon/locker/Locker.kt"
        const val MAIN_APPLICATION = "composeApp/src/androidMain/kotlin/coredevices/coreapp/MainApplication.kt"
        const val APP_ROOT = "composeApp/src/commonMain/kotlin/coredevices/coreapp/ui/App.kt"
        const val DECLARATION =
            "fun getCoreRoomDatabase(ctx: PlatformContext, callbacks: List<RoomDatabase.Callback>): CoreDatabase {"
    }
}
