package com.anopticlabs.gravel.rebble

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.platform.app.InstrumentationRegistry
import com.russhwolf.settings.SharedPreferencesSettings
import coredevices.database.AppstoreCollection
import coredevices.database.AppstoreSource
import coredevices.database.CoreDatabase
import coredevices.database.HEARTED_COLLECTION_SLUG
import coredevices.database.HeartEntity
import coredevices.pebble.services.AppStoreHome
import coredevices.pebble.services.AppstoreCache
import coredevices.pebble.services.AppstoreSourceInitializer
import coredevices.pebble.services.INITIAL_APPSTORE_SOURCES
import coredevices.pebble.services.StoreAppResponse
import coredevices.pebble.services.StoreCategory
import coredevices.pebble.services.REBBLE_FEED_URL
import io.rebble.libpebblecommon.locker.AppType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals

/** [ResetBuiltInRebbleStore] against real SQLite with `CoreDatabase`'s schema, driver and foreign keys. */
class RebbleStoreResetTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = context.getDatabasePath("rebble-store-reset-test.db")
    private val prefs = context.getSharedPreferences("rebble-store-reset-test", Context.MODE_PRIVATE)
    private val acknowledgement = RebbleStoreAcknowledgement(SharedPreferencesSettings(prefs))

    private fun open(vararg callbacks: RoomDatabase.Callback): CoreDatabase =
        Room.databaseBuilder<CoreDatabase>(context, file.absolutePath)
            .setDriver(BundledSQLiteDriver())
            .apply { callbacks.forEach(::addCallback) }
            .build()

    @Before
    @After
    fun deleteTheTestDatabase() {
        context.deleteDatabase(file.absolutePath)
        prefs.edit().clear().commit()
    }

    /** A signed-in user's database from an earlier version: every store on, each with a collection, a Hearted list and a heart. */
    private fun seed(): List<Int> = runBlocking {
        val db = open()
        val sources = INITIAL_APPSTORE_SOURCES.map { it.copy(enabled = true) } +
            AppstoreSource(url = "https://rebble-mirror.example.org/api", title = "Rebble mirror")
        val ids = sources.map { db.appstoreSourceDao().insertSource(it).toInt() }
        for (id in ids) {
            db.appstoreCollectionDao().insertOrUpdateCollection(
                AppstoreCollection(sourceId = id, title = "All", slug = "all", type = AppType.Watchapp, enabled = true),
            )
            db.appstoreCollectionDao().insertOrUpdateCollection(
                AppstoreCollection(
                    sourceId = id, title = "Hearted", slug = HEARTED_COLLECTION_SLUG, type = AppType.Watchapp,
                    enabled = true, synthetic = true,
                ),
            )
            db.heartsDao().addHeart(HeartEntity(sourceId = id, appId = "app-$id"))
        }
        db.close()
        ids
    }

    private object NoCache : AppstoreCache {
        override suspend fun readApp(id: String, parameters: Map<String, String>, source: AppstoreSource): StoreAppResponse? = error("unused")
        override suspend fun writeApp(app: StoreAppResponse, parameters: Map<String, String>, source: AppstoreSource) = error("unused")
        override suspend fun writeCategories(categories: List<StoreCategory>, type: AppType, source: AppstoreSource) = error("unused")
        override suspend fun readCategories(type: AppType, source: AppstoreSource): List<StoreCategory>? = error("unused")
        override suspend fun writeHome(home: AppStoreHome, type: AppType, source: AppstoreSource, parameters: Map<String, String>) = error("unused")
        override suspend fun readHome(type: AppType, source: AppstoreSource, parameters: Map<String, String>): AppStoreHome? = error("unused")
        override suspend fun clearCache() = error("the initializer re-initialized the store list")
    }

    private data class Stored(val enabled: List<Int>, val collections: List<Pair<Int, String>>, val hearts: List<Int>)

    private fun read(db: CoreDatabase) = runBlocking {
        Stored(
            enabled = db.appstoreSourceDao().getAllEnabledSources().map { it.id }.sorted(),
            collections = db.appstoreCollectionDao().getAllCollections().map { it.sourceId to it.slug }.sortedBy { it.toString() },
            hearts = db.heartsDao().getAllHeartsFlow().first().map { it.sourceId }.sorted(),
        )
    }

    @Test
    fun withoutTheAcknowledgementTheBuiltInStoreTurnsOffAndLosesItsHeartsAndHeartedList() {
        val (pebble, builtIn, added) = seed()
        val db = open(ResetBuiltInRebbleStore(acknowledgement))
        val stored = read(db)
        db.close()
        assertEquals(listOf(pebble, added), stored.enabled)
        assertEquals(listOf(pebble, added), stored.hearts)
        val kept = listOf(pebble, builtIn, added).map { it to "all" } +
            listOf(pebble, added).map { it to HEARTED_COLLECTION_SLUG }
        assertEquals(kept.sortedBy { it.toString() }, stored.collections)
    }

    @Test
    fun theStartupInitializerAfterTheResetKeepsOneBuiltInRebbleStoreOff() = runBlocking {
        val (pebble, builtIn, added) = seed()
        val db = open(ResetBuiltInRebbleStore(acknowledgement))
        AppstoreSourceInitializer(db.appstoreSourceDao(), NoCache).initAppstoreSourcesDB()
        val all = db.appstoreSourceDao().getAllSources().first()
        db.close()
        assertEquals(listOf(pebble, builtIn, added), all.map { it.id }.sorted())
        assertEquals(listOf(false), all.filter { it.url == REBBLE_FEED_URL }.map { it.enabled })
    }

    @Test
    fun withTheAcknowledgementRecordedTheResetChangesNothing() {
        seed()
        val before = open().let { db -> read(db).also { db.close() } }
        acknowledgement.record()
        val db = open(ResetBuiltInRebbleStore(acknowledgement))
        val after = read(db)
        db.close()
        assertEquals(before, after)
    }
}
