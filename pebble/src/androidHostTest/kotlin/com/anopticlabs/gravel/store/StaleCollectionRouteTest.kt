package com.anopticlabs.gravel.store

import androidx.paging.LoadState
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import coredevices.database.AppstoreSource
import coredevices.database.AppstoreSourceDao
import coredevices.pebble.Platform
import coredevices.pebble.ui.AppStoreCollectionScreenViewModel
import coredevices.pebble.ui.CommonApp
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.locker.AppType
import io.rebble.libpebblecommon.metadata.WatchType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

@OptIn(ExperimentalCoroutinesApi::class)
class StaleCollectionRouteTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun installMain() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun restoreMain() = Dispatchers.resetMain()

    // Collects through PagingDataPresenter, which the screen's LazyPagingItems uses; its spinner shows while refresh is
    // Loading.
    @Test
    fun aCollectionOfADeletedSourceShowsNoAppsAndStopsLoading() = runTest(dispatcher) {
        val vm = AppStoreCollectionScreenViewModel(unusedLibPebble, Platform.Android, NoSources, 7, "collection/all", AppType.Watchface)
        vm.maybeLoad(WatchType.BASALT)
        advanceUntilIdle()
        val presenter = object : PagingDataPresenter<CommonApp>(dispatcher) {
            override suspend fun presentPagingDataEvent(event: PagingDataEvent<CommonApp>) {}
        }
        val collecting = launch { assertNotNull(vm.loadedApps).collect { presenter.collectFrom(it) } }
        advanceUntilIdle()
        assertEquals(0, presenter.size)
        assertIs<LoadState.NotLoading>(presenter.loadStateFlow.value?.refresh)
        collecting.cancel()
    }

    private val unusedLibPebble = java.lang.reflect.Proxy.newProxyInstance(
        LibPebble::class.java.classLoader, arrayOf(LibPebble::class.java),
    ) { _, method, _ -> error("${method.name} is not used here") } as LibPebble

    private object NoSources : AppstoreSourceDao {
        override suspend fun getSourceById(sourceId: Int): AppstoreSource? = null
        override suspend fun insertSource(source: AppstoreSource): Long = error("unused")
        override fun getAllSources(): Flow<List<AppstoreSource>> = error("unused")
        override fun getAllEnabledSourcesFlow(): Flow<List<AppstoreSource>> = error("unused")
        override suspend fun getAllEnabledSources(): List<AppstoreSource> = error("unused")
        override suspend fun deleteSourceById(sourceId: Int) = error("unused")
        override suspend fun setSourceEnabled(sourceId: Int, isEnabled: Boolean) = error("unused")
    }
}
