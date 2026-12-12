package com.anopticlabs.gravel.rebble

import com.russhwolf.settings.MapSettings
import coredevices.database.AppstoreSource
import coredevices.database.AppstoreSourceDao
import coredevices.pebble.Platform
import coredevices.pebble.services.APPSEARCH_HOST
import coredevices.pebble.services.AppStoreHome
import coredevices.pebble.services.AppstoreCache
import coredevices.pebble.services.AppstoreService
import coredevices.pebble.services.INITIAL_APPSTORE_SOURCES
import coredevices.pebble.services.PebbleHttpClient
import coredevices.pebble.services.REBBLE_FEED_URL
import coredevices.pebble.services.StoreAppResponse
import coredevices.pebble.services.StoreCategory
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.locker.AppType
import io.rebble.libpebblecommon.metadata.WatchType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The store client [AppstoreService] builds for each store, sending through a mock engine that counts requests. */
class RebbleStoreClientTest {
    private val pebble = INITIAL_APPSTORE_SOURCES.first().copy(id = 1)
    private val builtIn = INITIAL_APPSTORE_SOURCES.last().copy(id = 2)
    private val added = AppstoreSource(id = 3, url = "$REBBLE_FEED_URL/mirror", title = "Rebble mirror")

    private fun service(
        source: AppstoreSource,
        builtInOn: Boolean,
        http: HttpClient,
        searchEngine: HttpClientEngine? = null,
    ): AppstoreService {
        val acknowledgement = RebbleStoreAcknowledgement(MapSettings()).apply { record() }
        val switch = RebbleStoreSwitch(Sources(builtIn.copy(enabled = builtInOn)), acknowledgement)
        return AppstoreService(
            Platform.Android, http, source, NoCache, unused(), unused(), unused(),
            PebbleHttpClient(unused(), http, lazy { unused<LibPebble>() }), unused(), switch, searchEngine,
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

    @Test
    fun onlyTheBuiltInRebbleStoresSearchIsRefusedWhileItIsOff() = runTest {
        val http = HttpClient(MockEngine { error("no request expected") })
        assertEquals(true, service(builtIn, builtInOn = false, http).searchRefused())
        assertEquals(false, service(builtIn, builtInOn = true, http).searchRefused())
        assertEquals(false, service(pebble, builtInOn = false, http).searchRefused())
        assertEquals(false, service(added, builtInOn = false, http).searchRefused())
    }

    /** The host of each request one store search sends, every reply answering [status]. */
    private suspend fun searchHosts(source: AppstoreSource, status: HttpStatusCode): List<String> {
        val hosts = mutableListOf<String>()
        val engine = MockEngine { request ->
            hosts += request.url.host
            if (status == HttpStatusCode.OK) {
                respond(
                    content = """{"hits":[],"nbHits":0,"page":0,"nbPages":0,"hitsPerPage":20,"processingTimeMS":1,"query":"Horizon","params":"query=Horizon"}""",
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            } else {
                respondError(status)
            }
        }
        val http = HttpClient(MockEngine { error("the search must not use the store's HTTP client") })
        // The search client's own timeouts run on the real clock (see AppstoreSearchParamsTest).
        withContext(Dispatchers.Default) {
            service(source, builtInOn = true, http, searchEngine = engine).search("Horizon", AppType.Watchface, WatchType.BASALT)
        }
        return hosts
    }

    @Test
    fun thePebbleStoreSearchesCoresSearchHost() = runTest {
        assertEquals(listOf(APPSEARCH_HOST), searchHosts(pebble, HttpStatusCode.OK))
    }

    @Test
    fun anErrorFromCoresSearchHostIsNotRetriedOnAnotherHost() = runTest {
        val hosts = searchHosts(pebble, HttpStatusCode.ServiceUnavailable)
        assertTrue(hosts.isNotEmpty())
        assertEquals(setOf(APPSEARCH_HOST), hosts.toSet(), "hosts asked: $hosts")
    }

    @Test
    fun theRebbleStoreStillSearchesItsOwnAlgoliaApp() = runTest {
        assertEquals(listOf("7683OW76EQ-dsn.algolia.net"), searchHosts(builtIn, HttpStatusCode.OK))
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
