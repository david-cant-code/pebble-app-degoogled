package com.anopticlabs.gravel.pkjs

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.rebble.libpebblecommon.database.Database
import io.rebble.libpebblecommon.database.entity.LockerEntry
import io.rebble.libpebblecommon.database.entity.LockerEntryPlatform
import kotlinx.coroutines.test.TestScope
import kotlin.coroutines.ContinuationInterceptor
import kotlin.uuid.Uuid

/** An in-memory database whose queries run in the test's virtual time. */
internal fun TestScope.testDatabase(): Database = Room.inMemoryDatabaseBuilder<Database>()
    .setDriver(BundledSQLiteDriver())
    .setQueryCoroutineContext(coroutineContext[ContinuationInterceptor]!!)
    .build()

internal fun lockerEntry(app: Uuid, systemApp: Boolean = false, orderIndex: Int = 0, flags: Int = 0) = LockerEntry(
    id = app, version = "1.0", title = "A", type = "watchface", developerName = "", configurable = false, pbwVersionCode = "",
    platforms = listOf(LockerEntryPlatform(app, sdkVersion = "5.78", processInfoFlags = flags, name = "basalt", pbwIconResourceId = 0)),
    systemApp = systemApp, orderIndex = orderIndex,
)
