package com.anopticlabs.gravel.rebble

import coredevices.database.AppstoreCollectionDao
import coredevices.database.AppstoreSourceDao
import coredevices.pebble.services.PebbleWebServices
import coredevices.pebble.ui.AppstoreSettingsScreenViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** What Configure Appstore Sources' refresh asks for. */
@OptIn(ExperimentalCoroutinesApi::class)
class StoreRefreshTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun installMain() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun restoreMain() = Dispatchers.resetMain()

    @Test
    fun theRefreshAsksOnlyForStoresThatAreOn() = runTest(dispatcher) {
        val enabledOnly = mutableListOf<Any?>()
        val web = proxy<PebbleWebServices> { name, args ->
            check(name == "fetchAppStoreHome") { "$name is not used here" }
            enabledOnly += args[2]
            emptyList<Any>()
        }
        val sources = proxy<AppstoreSourceDao> { name, _ -> check(name == "getAllSources"); flowOf(emptyList<Any>()) }
        val collections = proxy<AppstoreCollectionDao> { name, _ -> check(name == "getAllCollectionsFlow"); flowOf(emptyList<Any>()) }
        AppstoreSettingsScreenViewModel(sources, collections, web).updateCollections()
        advanceUntilIdle()
        assertEquals(listOf<Any?>(true, true), enabledOnly)
    }

    private inline fun <reified T : Any> proxy(crossinline answer: (String, Array<Any?>) -> Any): T =
        java.lang.reflect.Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            answer(method.name, args ?: emptyArray())
        } as T
}
