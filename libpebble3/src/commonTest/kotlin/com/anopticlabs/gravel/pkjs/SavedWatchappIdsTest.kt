package com.anopticlabs.gravel.pkjs

import com.russhwolf.settings.MapSettings
import io.rebble.libpebblecommon.LibPebbleConfig
import io.rebble.libpebblecommon.LibPebbleConfigFlow
import io.rebble.libpebblecommon.WatchConfigFlow
import io.rebble.libpebblecommon.database.dao.FakeLockerAppPermissionDao
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.PermanentWatchId
import io.rebble.libpebblecommon.database.entity.LockerEntry
import io.rebble.libpebblecommon.database.entity.LockerEntryAppstoreData
import io.rebble.libpebblecommon.js.JsTokenUtil
import io.rebble.libpebblecommon.locker.PermissionSetting
import io.rebble.libpebblecommon.locker.WatchappPermissionResolver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

/** What an app's saved data holds once a session is about to start. The permanent IDs are JsTokenUtilWatchappIdsTest's. */
class SavedWatchappIdsTest {
    private val app = Uuid.parse("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")
    private val config = MutableStateFlow(LibPebbleConfig())
    private val permissions = WatchappPermissionResolver(FakeLockerAppPermissionDao(), LibPebbleConfigFlow(config))
    private val tokens = JsTokenUtil(WatchConfigFlow(config), FakeWatchappIds(), permissions)
    private val stores = mutableMapOf<String, MapSettings>()
    private val serials = mutableListOf(SERIAL)
    private val savedIds = SavedWatchappIds(tokens, { serials }) { stores.getOrPut(it) { MapSettings() } }

    private fun entry(developer: String? = DEVELOPER, userToken: String? = null) = LockerEntry(
        id = app, version = "1.0", title = "A", type = "watchface", developerName = "", configurable = false,
        pbwVersionCode = "", platforms = emptyList(),
        appstoreData = developer?.let {
            LockerEntryAppstoreData(
                hearts = 0, developerId = it, timelineEnabled = false, removeLink = "", shareLink = "", pbwLink = "", userToken = userToken,
            )
        },
    )

    private fun save(vararg items: Pair<String, String>, store: String = "$app") {
        stores.getOrPut(store) { MapSettings() }.also { data -> items.forEach { (name, value) -> data.putString(name, value) } }
    }

    private fun saved(store: String = "$app") = stores.getValue(store).let { data -> data.keys.associateWith { data.getStringOrNull(it) } }

    private suspend fun startSession(entry: LockerEntry = entry(), declaredUuid: String = "$app") {
        val token = tokens.getWatchToken(app, entry.appstoreData?.developerId, SERIAL)
        savedIds.updateForSession(entry, declaredUuid, SERIAL, token)
    }

    private suspend fun permanentId(on: Boolean) = permissions.setWatchappPermission(
        app, PermanentWatchId, if (on) PermissionSetting.Allow else PermissionSetting.FollowGlobal,
    )

    @Test
    fun namesAndTextHoldingTheOldWatchIdGetTheAppsOwn() = runTest {
        save("${PERMANENT}_theme" to "dark", PERMANENT to "{\"units\":\"C\"}", "last" to "{\"watch\":\"$PERMANENT\",\"n\":1}", "plain" to "kept")
        save("${PERMANENT}_page" to PERMANENT, store = "$app-config")

        startSession()

        assertEquals(
            mapOf("${OWN}_theme" to "dark", OWN to "{\"units\":\"C\"}", "last" to "{\"watch\":\"$OWN\",\"n\":1}", "plain" to "kept"),
            saved(),
        )
        assertEquals(mapOf("${OWN}_page" to OWN), saved("$app-config"))
    }

    @Test
    fun savedDataFollowsThePermanentWatchIdSwitchBothWays() = runTest {
        save("${OWN}_theme" to "dark")

        permanentId(on = true)
        startSession()
        assertEquals(mapOf("${PERMANENT}_theme" to "dark"), saved())

        permanentId(on = false)
        startSession()
        assertEquals(mapOf("${OWN}_theme" to "dark"), saved())
    }

    @Test
    fun aSideloadedAppsPermanentIdIsReplacedToo() = runTest {
        save("${SIDELOADED}_theme" to "dark")

        startSession(entry(developer = null))

        assertEquals(mapOf("${OWN}_theme" to "dark"), saved())
    }

    @Test
    fun aListingOverASideloadedAppTakesItsPermanentIdOver() = runTest {
        save("${SIDELOADED}_theme" to "dark")

        permanentId(on = true)
        startSession()

        assertEquals(mapOf("${PERMANENT}_theme" to "dark"), saved())
    }

    @Test
    fun everyKnownWatchsIdIsReplacedWithThatWatchsOwn() = runTest {
        serials += OTHER_SERIAL
        val other = "watch:$app:$OTHER_SERIAL"
        save("${OWN}_theme" to "dark", "${other}_theme" to "light")

        permanentId(on = true)
        startSession()
        val otherPermanent = tokens.getWatchToken(app, DEVELOPER, OTHER_SERIAL)
        assertEquals(mapOf("${PERMANENT}_theme" to "dark", "${otherPermanent}_theme" to "light"), saved())
    }

    @Test
    fun theSessionsTokenDecidesWhenTheSwitchChangedSince() = runTest {
        save("${OWN}_theme" to "dark")
        permanentId(on = true)

        savedIds.updateForSession(entry(), "$app", SERIAL, OWN)

        assertEquals(mapOf("${OWN}_theme" to "dark"), saved())
    }

    @Test
    fun aWatchGravelHasNotStoredYetIsCovered() = runTest {
        serials.clear()
        save("${PERMANENT}_theme" to "dark")

        startSession()

        assertEquals(mapOf("${OWN}_theme" to "dark"), saved())
    }

    @Test
    fun anItemAlreadyUnderTheCurrentIdIsKept() = runTest {
        save("${OWN}_theme" to "current", "${PERMANENT}_theme" to "old")

        startSession()

        assertEquals(mapOf("${OWN}_theme" to "current"), saved())
    }

    @Test
    fun ofTwoOldItemsTheListingsIsKeptOverTheSideloadedApps() = runTest {
        val listing = "${PERMANENT}_theme" to "listing"
        val sideloaded = "${SIDELOADED}_theme" to "sideloaded"
        for (items in listOf(listOf(listing, sideloaded), listOf(sideloaded, listing))) {
            stores.clear()
            save(*items.toTypedArray())

            startSession()

            assertEquals(mapOf("${OWN}_theme" to "listing"), saved())
        }
    }

    @Test
    fun savedDataWaitsForIdsThatOutlastTheProcess() = runTest {
        save("${PERMANENT}_theme" to "dark")
        val passing = JsTokenUtil(WatchConfigFlow(config), FakeWatchappIds(lasting = false), permissions)

        SavedWatchappIds(passing, { serials }) { stores.getOrPut(it) { MapSettings() } }.updateForSession(entry(), "$app", SERIAL, OWN)

        assertEquals(mapOf("${PERMANENT}_theme" to "dark"), saved())
    }

    @Test
    fun theAppsDataIsFoundUnderTheUuidItsFileSpells() = runTest {
        val declared = "$app".uppercase()
        save("${PERMANENT}_theme" to "dark", store = declared)

        startSession(declaredUuid = declared)

        assertEquals(mapOf("${OWN}_theme" to "dark"), saved(declared))
    }

    @Test
    fun savedTimelineTokensBecomeTheAppsTimelineId() = runTest {
        save("timelineToken" to "emulated-dummy-token", "rebble" to "SBabc123")

        startSession(entry(userToken = "SBabc123"))

        assertEquals(mapOf("timelineToken" to "timeline:$app", "rebble" to "timeline:$app"), saved())
    }

    @Test
    fun aBlankRebbleTokenAndAnotherAppsIdChangeNothing() = runTest {
        val other = "watch:1b2c3d4e-5f6a-4b7c-9d8e-0f1a2b3c4d5e:$SERIAL"
        save("a" to "b", "" to "empty name", "other" to other)

        startSession(entry(userToken = ""))

        assertEquals(mapOf("a" to "b", "" to "empty name", "other" to other), saved())
    }

    private companion object {
        const val SERIAL = "Q402445E027E"
        const val OTHER_SERIAL = "C402445E0111"
        const val DEVELOPER = "52b1c2d3e4f5a6b7c8d9e0f1"
        const val PERMANENT = "efd152dd01514dc5933dfc3bebe229a8"
        const val SIDELOADED = "c41e08507e63e9f4d709e464091c2dcc"
        const val OWN = "watch:0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d:$SERIAL"
    }
}
