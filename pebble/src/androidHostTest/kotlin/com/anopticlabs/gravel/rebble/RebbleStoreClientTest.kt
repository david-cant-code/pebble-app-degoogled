package com.anopticlabs.gravel.rebble

import com.russhwolf.settings.MapSettings
import coredevices.database.AppstoreSource
import coredevices.database.AppstoreSourceDao
import coredevices.pebble.Platform
import coredevices.pebble.services.AppStoreHome
import coredevices.pebble.services.AppstoreCache
import coredevices.pebble.services.AppstoreService
import coredevices.pebble.services.INITIAL_APPSTORE_SOURCES
import coredevices.pebble.services.PebbleHttpClient
import coredevices.pebble.services.REBBLE_FEED_URL
import coredevices.pebble.services.StoreAppResponse
import coredevices.pebble.services.StoreCategory
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.locker.AppType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The store client [AppstoreService] builds for each store, sending through a mock engine that counts requests. */
class RebbleStoreClientTest {
    private val pebble = INITIAL_APPSTORE_SOURCES.first().copy(id = 1)
    private val builtIn = INITIAL_APPSTORE_SOURCES.last().copy(id = 2)
    private val added = AppstoreSource(id = 3, url = "$REBBLE_FEED_URL/mirror", title = "Rebble mirror")

    private fun service(source: AppstoreSource, builtInOn: Boolean, http: HttpClient): AppstoreService {
        val acknowledgement = RebbleStoreAcknowledgement(MapSettings()).apply { record() }
        val switch = RebbleStoreSwitch(Sources(builtIn.copy(enabled = builtInOn)), acknowledgement)
        return AppstoreService(
            Platform.Android, http, source, NoCache, unused(), unused(), unused(),
            PebbleHttpClient(unused(), http, lazy { unused<LibPebble>() }), unused(), switch,
        )
    }

    private suspend fun requestsSent(source: AppstoreSource, builtInOn: Boolean): Int {
        var sent = 0
        val http = HttpClient(MockEngine { sent++; respondError(HttpStatusCode.NotFound) })
        service(source, builtInOn, http).fetchAppStoreApp("5546f6e8c3a4e30a5c00002e", hardwarePlatform = null, useCache = false)
        return sent
    }

    @Test
    fun theBuiltInRebbleStoreSendsNothingWhileItIsOff() = runTest {
        assertEquals(0, requestsSent(builtIn, builtInOn = false))
        assertEquals(1, requestsSent(builtIn, builtInOn = true))
    }

    @Test
    fun otherStoresSendWhileTheBuiltInRebbleStoreIsOff() = runTest {
        assertEquals(1, requestsSent(pebble, builtInOn = false))
        assertEquals(1, requestsSent(added, builtInOn = false))
    }

    // The search index is a third party's (Algolia), so this asks the decision rather than sending a search.
    @Test
    fun onlyTheBuiltInRebbleStoresSearchIsRefusedWhileItIsOff() = runTest {
        val http = HttpClient(MockEngine { error("no request expected") })
        assertEquals(true, service(builtIn, builtInOn = false, http).searchRefused())
        assertEquals(false, service(builtIn, builtInOn = true, http).searchRefused())
        assertEquals(false, service(pebble, builtInOn = false, http).searchRefused())
        assertEquals(false, service(added, builtInOn = false, http).searchRefused())
    }

    private inline fun <reified T : Any> unused(): T = java.lang.reflect.Proxy.newProxyInstance(
        T::class.java.classLoader, arrayOf(T::class.java),
    ) { _, method, _ -> error("${method.name} is not used here") } as T

    private object NoCache : AppstoreCache {
        override suspend fun readApp(id: String, parameters: Map<String, String>, source: AppstoreSource): StoreAppResponse? = null
        override suspend fun writeApp(app: StoreAppResponse, parameters: Map<String, String>, source: AppstoreSource) {}
        override suspend fun writeCategories(categories: List<StoreCategory>, type: AppType, source: AppstoreSource) {}
        override suspend fun readCategories(type: AppType, source: AppstoreSource): List<StoreCategory>? = null
        override suspend fun writeHome(home: AppStoreHome, type: AppType, source: AppstoreSource, parameters: Map<String, String>) {}
        override suspend fun readHome(type: AppType, source: AppstoreSource, parameters: Map<String, String>): AppStoreHome? = null
        override suspend fun clearCache() {}
    }

    private class Sources(private vararg val all: AppstoreSource) : AppstoreSourceDao {
        override suspend fun getAllEnabledSources(): List<AppstoreSource> = all.filter { it.enabled }
        override suspend fun insertSource(source: AppstoreSource): Long = error("unused")
        override fun getAllSources(): Flow<List<AppstoreSource>> = flowOf(all.toList())
        override fun getAllEnabledSourcesFlow(): Flow<List<AppstoreSource>> = error("unused")
        override suspend fun deleteSourceById(sourceId: Int) = error("unused")
        override suspend fun setSourceEnabled(sourceId: Int, isEnabled: Boolean) = error("unused")
        override suspend fun getSourceById(sourceId: Int): AppstoreSource? = error("unused")
    }
}
