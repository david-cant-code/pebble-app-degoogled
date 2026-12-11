package com.anopticlabs.gravel.locker

import io.rebble.libpebblecommon.locker.SystemApps
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class BuiltInWatchAppsTest {

    @Test
    fun holdsExactlyTheIdsSystemAppIdsDeclaresAndTheFirmwareProcessIds() {
        val source = File("src/commonMain/kotlin/io/rebble/libpebblecommon/SystemAppIDs.kt").readText()
        val declarations = Regex("""\bval\s+\w+""").findAll(source).count()
        val parsed = Regex("""Uuid\.parse\("([0-9A-Fa-f-]+)"\)""").findAll(source).map { Uuid.parse(it.groupValues[1]) }.toList()
        val fromLongs = if ("Uuid.fromLongs(0, 0)" in source) listOf(Uuid.fromLongs(0, 0)) else emptyList()
        val declared = (parsed + fromLongs).toSet()
        assertEquals(declarations, parsed.size + fromLongs.size, "a declaration this test cannot read")
        assertEquals(declared + FIRMWARE_PROCESS_IDS, BUILT_IN_WATCH_APP_IDS)
    }

    @Test
    fun theFirmwareProcessIdsAreTheEightReadFromPebbleOs() {
        val expected = setOf(
            "674271bc-f4fa-4536-97f3-8849a5ba75a4", // App Fetch
            "e9475244-5bbe-4e0f-a637-a218af4c3110", // LOW_POWER_FACE
            "07e0d9cb-8957-4bf7-9d42-aaaaaaaaaaaa", // QUICK_LAUNCH_SETUP
            "dec0424c-0625-4878-b1f2-147e57e83688", // LAUNCHER_MENU
            "4a71eb65-238d-4faa-b2a0-112aa910d7b4", // BATTERY_CRITICAL
            "de6da17f-1a10-4725-adbb-1efc22e43f04", // QUICK_LAUNCH_NOTHING
            "130fb6d7-da9e-485a-87ca-a5ca4bf21912", // Panic App
            "f29f18ac-bbec-452b-9262-49c4f6e5c920", // Progress UI
        ).map(Uuid::parse).toSet()
        assertEquals(expected, FIRMWARE_PROCESS_IDS)
        expected.forEach { assertTrue(it in BUILT_IN_WATCH_APP_IDS, it.toString()) }
    }

    @Test
    fun coversEveryBuiltInTheLockerLists() {
        SystemApps.entries.forEach { assertTrue(it.uuid in BUILT_IN_WATCH_APP_IDS, it.name) }
    }
}
