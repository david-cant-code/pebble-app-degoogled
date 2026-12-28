package com.anopticlabs.gravel.locker

import androidx.test.platform.app.InstrumentationRegistry
import com.anopticlabs.gravel.pkjs.HmacWatchappIds
import com.anopticlabs.gravel.pkjs.SavedWatchappIds
import com.russhwolf.settings.MapSettings
import io.rebble.libpebblecommon.LibPebbleConfig
import io.rebble.libpebblecommon.LibPebbleConfigFlow
import io.rebble.libpebblecommon.WatchConfigFlow
import io.rebble.libpebblecommon.database.entity.LockerEntry
import io.rebble.libpebblecommon.database.entity.LockerEntryAppstoreData
import io.rebble.libpebblecommon.js.JsTokenUtil
import io.rebble.libpebblecommon.locker.WatchappPermissionResolver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

/** The timeline tokens Rebble gave apps, dropped from an in-memory locker and from the apps' saved data. */
class RebbleTimelineTokensTest {
    private val database = testDatabase(InstrumentationRegistry.getInstrumentation().targetContext)
    private val locker = database.lockerEntryDao()
    private val config = MutableStateFlow(LibPebbleConfig())
    private val permissions = WatchappPermissionResolver(database.lockerAppPermissionDao(), LibPebbleConfigFlow(config))
    private val ids = HmacWatchappIds { ByteArray(32) { 7 } }
    private val stores = mutableMapOf<String, MapSettings>()
    private val savedIds =
        SavedWatchappIds(JsTokenUtil(WatchConfigFlow(config), ids, permissions), { emptyList() }) { stores.getOrPut(it) { MapSettings() } }

    @After
    fun cleanUp() = database.close()

    private fun entry(id: Uuid, userToken: String?) = LockerEntry(
        id = id, version = "1.0", title = "$id", type = "watchface", developerName = "", configurable = false,
        pbwVersionCode = "", platforms = emptyList(), orderIndex = 3,
        appstoreData = LockerEntryAppstoreData(
            hearts = 5, developerId = "developer", timelineEnabled = true, removeLink = "", shareLink = "", pbwLink = "link", userToken = userToken,
        ),
    )

    @Test
    fun theTokensLeaveTheLockerAndTheAppsSavedDataAndNothingElseChanges() = runBlocking {
        val installed = entry(Uuid.random(), "SBinstalled")
        val capitals = entry(Uuid.random(), "SBcapitals")
        val removed = entry(Uuid.random(), "SBremoved")
        val without = entry(Uuid.random(), null)
        listOf(installed, capitals, removed, without).forEach { locker.insertOrReplace(it) }
        locker.markForDeletion(removed.id)
        stores["${installed.id}"] = MapSettings("token" to "SBinstalled", "other" to "kept")
        stores["${capitals.id}".uppercase()] = MapSettings("token" to "SBcapitals")
        stores["${removed.id}"] = MapSettings("token" to "SBremoved")

        val before = locker.getAll()

        savedIds.dropRebbleTimelineTokens(locker)
        assertEquals(before, locker.getAll(), "a token left the locker before its saved copies were known to be gone")
        savedIds.dropRebbleTimelineTokens(locker)

        assertEquals(emptyList(), locker.getAllWithUserToken())
        assertEquals(3, before.size)
        assertEquals(before.map { it.copy(appstoreData = it.appstoreData?.copy(userToken = null)) }, locker.getAll())
        assertEquals(ids.timelineId(installed.id), stores.getValue("${installed.id}").getStringOrNull("token"))
        assertEquals("kept", stores.getValue("${installed.id}").getStringOrNull("other"))
        assertEquals(ids.timelineId(capitals.id), stores.getValue("${capitals.id}".uppercase()).getStringOrNull("token"))
        assertEquals(ids.timelineId(removed.id), stores.getValue("${removed.id}").getStringOrNull("token"))
    }

    // The session's replacement can still be on its way to the disk.
    @Test
    fun aLaunchWhereASessionCameFirstKeepsTheTokensInTheLocker() = runBlocking {
        val app = entry(Uuid.random(), "SBtoken")
        locker.insertOrReplace(app)
        stores["${app.id}"] = MapSettings("token" to "SBtoken")

        savedIds.updateForSession(app, "${app.id}", serial = "serial", watchToken = "token")
        assertEquals(ids.timelineId(app.id), stores.getValue("${app.id}").getStringOrNull("token"))
        savedIds.dropRebbleTimelineTokens(locker)

        assertEquals("SBtoken", locker.getAllWithUserToken().single().appstoreData?.userToken)
    }
}
