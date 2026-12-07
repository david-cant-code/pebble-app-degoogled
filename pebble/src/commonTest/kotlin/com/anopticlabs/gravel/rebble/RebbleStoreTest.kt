package com.anopticlabs.gravel.rebble

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import com.russhwolf.settings.MapSettings
import coredevices.database.AppstoreSource
import coredevices.database.AppstoreSourceDao
import coredevices.pebble.services.AppStoreHome
import coredevices.pebble.services.AppstoreCache
import coredevices.pebble.services.AppstoreSourceInitializer
import coredevices.pebble.services.INITIAL_APPSTORE_SOURCES
import coredevices.pebble.services.PEBBLE_FEED_URL
import coredevices.pebble.services.REBBLE_FEED_URL
import coredevices.pebble.services.StoreAppResponse
import coredevices.pebble.services.StoreCategory
import coredevices.pebble.ui.canBeDeleted
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import io.ktor.client.request.get
import io.rebble.libpebblecommon.locker.AppType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RebbleStoreTest {
    private val pebble = INITIAL_APPSTORE_SOURCES.first().copy(id = 1)
    private val builtIn = INITIAL_APPSTORE_SOURCES.last().copy(id = 2)
    // A Rebble store added by hand at another address; Settings refuses an address already listed.
    private val added = AppstoreSource(id = 3, url = "https://rebble-mirror.example.org/api", title = "Rebble mirror")

    @Test
    fun theBuiltInRebbleAppStoreIsListedOffAfterThePebbleAppStore() {
        assertEquals(listOf(PEBBLE_FEED_URL, REBBLE_FEED_URL), INITIAL_APPSTORE_SOURCES.map { it.url })
        assertEquals(listOf(true, false), INITIAL_APPSTORE_SOURCES.map { it.enabled })
        assertEquals(listOf(false, true), INITIAL_APPSTORE_SOURCES.map { it.isBuiltInRebbleStore() })
    }

    @Test
    fun aRebbleStoreAddedInSettingsIsNotTheBuiltInOne() {
        assertFalse(added.isBuiltInRebbleStore())
        assertFalse(AppstoreSource(url = REBBLE_FEED_URL, title = "Rebble, no search keys").isBuiltInRebbleStore())
    }

    @Test
    fun theInitializerLeavesTheBuiltInRebbleStoreOn() = runTest {
        val builtInOn = builtIn.copy(enabled = true)
        val dao = FakeSourceDao(listOf(pebble, builtInOn))
        AppstoreSourceInitializer(dao, NoCache).initAppstoreSourcesDB()
        // Launched work gets half a second of real time to change the source.
        val change = withContext(Dispatchers.Default) { withTimeoutOrNull(500) { dao.changes.first() } }
        assertNull(change)
        assertEquals(builtInOn, dao.sources.value.single { it.id == builtIn.id })
    }

    @Test
    fun onlyAStoreAddedInSettingsCanBeDeleted() {
        assertTrue(added.canBeDeleted())
        assertTrue(AppstoreSource(url = "https://store.example/api", title = "Example").canBeDeleted())
        assertFalse(pebble.canBeDeleted())
        assertFalse(builtIn.canBeDeleted())
    }

    @Test
    fun onlyTurningOnTheBuiltInRebbleAppStoreAsksFirst() {
        assertTrue(builtIn.asksBeforeTurningOn())
        assertFalse(builtIn.copy(enabled = true).asksBeforeTurningOn())
        assertFalse(added.copy(enabled = false).asksBeforeTurningOn())
        assertFalse(pebble.copy(enabled = false).asksBeforeTurningOn())
    }

    @Test
    fun onlyTickingTheBuiltInRebbleStoreOnAsksFirst() {
        val listed = listOf(pebble.copy(enabled = false), builtIn, added.copy(enabled = false))
        assertTrue(listed.asksBeforeTurningOn(builtIn.id, isEnabled = true))
        assertFalse(listed.asksBeforeTurningOn(builtIn.id, isEnabled = false))
        assertFalse(listed.asksBeforeTurningOn(pebble.id, isEnabled = true))
        assertFalse(listed.asksBeforeTurningOn(added.id, isEnabled = true))
        assertFalse(listed.asksBeforeTurningOn(99, isEnabled = true))
    }

    @Test
    fun turningOnRecordsTheAcknowledgementBeforeTheStoreTurnsOn() = runTest {
        val acknowledgement = RebbleStoreAcknowledgement(MapSettings())
        val dao = FakeSourceDao(listOf(pebble, builtIn))
        dao.onSetEnabled = { assertTrue(acknowledgement.isRecorded, "the store turned on before the acknowledgement") }
        turnOnAfterAcknowledgement(acknowledgement, dao, builtIn.id)
        assertTrue(dao.sources.value.single { it.id == builtIn.id }.enabled)
    }

    @Test
    fun theStoreIsOnOnlyWithItsRowOnAndTheAcknowledgementRecorded() = runTest {
        suspend fun isOn(rowOn: Boolean, acknowledged: Boolean, others: List<AppstoreSource> = emptyList()): Boolean {
            val acknowledgement = RebbleStoreAcknowledgement(MapSettings())
            if (acknowledged) acknowledgement.record()
            return RebbleStoreSwitch(FakeSourceDao(listOf(builtIn.copy(enabled = rowOn)) + others), acknowledgement).isOn()
        }
        assertTrue(isOn(rowOn = true, acknowledged = true))
        assertFalse(isOn(rowOn = true, acknowledged = false))
        assertFalse(isOn(rowOn = false, acknowledged = true))
        assertFalse(isOn(rowOn = false, acknowledged = true, others = listOf(added.copy(enabled = true))))
    }

    @Test
    fun rebbleHostsAndGoogleStorageAreRecognized() {
        val rebble = listOf(
            "https://assets2.rebble.io/exact/144x168/Wn2zo34FTwuUw2lAEHVl",
            "https://appstore-api.rebble.io/api/v1/home/apps",
            "https://rebble.io/",
            "https://storage.googleapis.com/rebble-pbws/pbw/594cbafcb67f9fcab30013a2.pbw",
            "https://assets2%2Erebble.io/a.png",
            "https://assets2.xn--rebble-.io/a.png",
        )
        val elsewhere = listOf(
            "https://assets.repebble.com/a.png",
            "https://rebble.io.example.org/a.png",
            "https://notrebble.io/a.png",
            "not a link",
        )
        assertEquals(rebble, rebble.filter(::isRebbleHosted))
        assertEquals(emptyList(), elsewhere.filter(::isRebbleHosted))
    }

    @Test
    fun theStoresClientSendsNothingWhileTheStoreIsOff() = runTest {
        val acknowledgement = RebbleStoreAcknowledgement(MapSettings()).apply { record() }
        val dao = FakeSourceDao(listOf(builtIn))
        var sent = 0
        val client = HttpClient(MockEngine { sent++; respondOk() }) {
            install(refuseWhileRebbleStoreOff(RebbleStoreSwitch(dao, acknowledgement)))
        }
        assertFailsWith<RebbleStoreOffException> { client.get(REBBLE_FEED_URL) }
        assertEquals(0, sent)
        dao.setSourceEnabled(builtIn.id, true)
        client.get(REBBLE_FEED_URL)
        assertEquals(1, sent)
    }

    @Test
    fun theResetRunsNoStatementOnceTheAcknowledgementIsRecorded() {
        val prepared = mutableListOf<String>()
        val recording = object : SQLiteConnection {
            override fun prepare(sql: String): SQLiteStatement {
                prepared += sql
                throw IllegalStateException("not a real database")
            }
            override fun close() {}
        }
        val acknowledgement = RebbleStoreAcknowledgement(MapSettings())
        ResetBuiltInRebbleStore(acknowledgement).onOpen(recording)
        assertTrue(prepared.isNotEmpty())
        prepared.clear()
        acknowledgement.record()
        ResetBuiltInRebbleStore(acknowledgement).onOpen(recording)
        assertEquals(emptyList(), prepared)
    }

    @Test
    fun aFailedResetDoesNotEscapeTheCallback() {
        val failing = object : SQLiteConnection {
            override fun prepare(sql: String): SQLiteStatement = throw IllegalStateException("disk I/O error")
            override fun close() {}
        }
        ResetBuiltInRebbleStore(RebbleStoreAcknowledgement(MapSettings())).onOpen(failing)
    }

    private object NoCache : AppstoreCache {
        override suspend fun readApp(id: String, parameters: Map<String, String>, source: AppstoreSource): StoreAppResponse? = error("unused")
        override suspend fun writeApp(app: StoreAppResponse, parameters: Map<String, String>, source: AppstoreSource) = error("unused")
        override suspend fun writeCategories(categories: List<StoreCategory>, type: AppType, source: AppstoreSource) = error("unused")
        override suspend fun readCategories(type: AppType, source: AppstoreSource): List<StoreCategory>? = error("unused")
        override suspend fun writeHome(home: AppStoreHome, type: AppType, source: AppstoreSource, parameters: Map<String, String>) = error("unused")
        override suspend fun readHome(type: AppType, source: AppstoreSource, parameters: Map<String, String>): AppStoreHome? = error("unused")
        override suspend fun clearCache() {}
    }

    private class FakeSourceDao(initial: List<AppstoreSource>) : AppstoreSourceDao {
        val sources = MutableStateFlow(initial)
        val changes = MutableSharedFlow<String>(replay = 8)
        var onSetEnabled: () -> Unit = {}

        override suspend fun insertSource(source: AppstoreSource): Long {
            changes.emit("insert ${source.url}")
            val id = (sources.value.maxOfOrNull { it.id } ?: 0) + 1
            sources.value += source.copy(id = id)
            return id.toLong()
        }

        override fun getAllSources(): Flow<List<AppstoreSource>> = sources

        override fun getAllEnabledSourcesFlow(): Flow<List<AppstoreSource>> = sources.map { all -> all.filter { it.enabled } }

        override suspend fun getAllEnabledSources(): List<AppstoreSource> = sources.value.filter { it.enabled }

        override suspend fun deleteSourceById(sourceId: Int) {
            changes.emit("delete $sourceId")
            sources.value = sources.value.filter { it.id != sourceId }
        }

        override suspend fun setSourceEnabled(sourceId: Int, isEnabled: Boolean) {
            onSetEnabled()
            changes.emit("enable $sourceId $isEnabled")
            sources.value = sources.value.map { if (it.id == sourceId) it.copy(enabled = isEnabled) else it }
        }

        override suspend fun getSourceById(sourceId: Int): AppstoreSource? = sources.value.firstOrNull { it.id == sourceId }
    }
}
