package com.anopticlabs.gravel.app

import com.russhwolf.settings.MapSettings
import coredevices.coreapp.STT_MODE_BEFORE_UPDATE_KEY
import coredevices.util.CoreConfig
import coredevices.util.CoreConfigHolder
import coredevices.util.STTConfig
import coredevices.util.models.CactusSTTMode
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RebbleSpeechModesTest {
    private val rebbleModes = listOf(CactusSTTMode.RebbleOnly, CactusSTTMode.RebbleFirst, CactusSTTMode.RebbleFallback)

    private fun speech(mode: CactusSTTMode) = STTConfig(
        mode = mode,
        modelName = "whisper-base",
        spokenLanguage = "de",
        serverUrl = "https://speech.example:8443/inference",
    )

    private fun holder(settings: MapSettings, stt: STTConfig) =
        CoreConfigHolder(defaultValue = CoreConfig(sttConfig = stt), settings = settings, json = Json)

    @Test
    fun aSelectedRebbleModeBecomesLocalOnlyAndTheRestOfTheSpeechSettingsStay() {
        for (mode in rebbleModes) {
            val settings = MapSettings()
            val holder = holder(settings, speech(mode))

            assertTrue(moveRebbleSpeechModesToLocal(settings, holder), "mode $mode")

            assertEquals(speech(CactusSTTMode.LocalOnly), holder.config.value.sttConfig, "mode $mode")
            val reread = holder(settings, speech(CactusSTTMode.RemoteOnly))
            assertEquals(CactusSTTMode.LocalOnly, reread.config.value.sttConfig.mode, "mode $mode, stored")
            assertFalse(settings.hasKey(STT_MODE_BEFORE_UPDATE_KEY), "mode $mode")
        }
    }

    @Test
    fun anyOtherSelectedModeIsLeftAlone() {
        for (mode in CactusSTTMode.entries - rebbleModes.toSet()) {
            val settings = MapSettings()
            val holder = holder(settings, speech(mode))

            assertFalse(moveRebbleSpeechModesToLocal(settings, holder), "mode $mode")

            assertEquals(speech(mode), holder.config.value.sttConfig, "mode $mode")
            assertFalse(settings.hasKey(STT_MODE_BEFORE_UPDATE_KEY), "mode $mode")
        }
    }

    @Test
    fun aStashedRebbleModeWithAPhoneLegBecomesLocalOnlyAndTheSelectedModeStays() {
        for (mode in listOf(CactusSTTMode.RebbleFirst, CactusSTTMode.RebbleFallback)) {
            val settings = MapSettings()
            settings.putInt(STT_MODE_BEFORE_UPDATE_KEY, mode.id)
            val holder = holder(settings, speech(CactusSTTMode.RemoteOnly))

            assertTrue(moveRebbleSpeechModesToLocal(settings, holder), "stash $mode")

            assertEquals(CactusSTTMode.LocalOnly.id, settings.getInt(STT_MODE_BEFORE_UPDATE_KEY, -1), "stash $mode")
            assertEquals(speech(CactusSTTMode.RemoteOnly), holder.config.value.sttConfig, "stash $mode")
        }
    }

    @Test
    fun aStashedRebbleOnlyIsDroppedAndAModePickedSinceStays() {
        for (selected in listOf(CactusSTTMode.RebbleOnly, CactusSTTMode.RemoteOnly)) {
            val settings = MapSettings()
            settings.putInt(STT_MODE_BEFORE_UPDATE_KEY, CactusSTTMode.RebbleOnly.id)
            val holder = holder(settings, speech(selected))

            assertTrue(moveRebbleSpeechModesToLocal(settings, holder), "selected $selected")

            assertFalse(settings.hasKey(STT_MODE_BEFORE_UPDATE_KEY), "selected $selected")
            val expected = if (selected == CactusSTTMode.RebbleOnly) CactusSTTMode.LocalOnly else selected
            assertEquals(speech(expected), holder.config.value.sttConfig, "selected $selected")
        }
    }

    @Test
    fun beforeMovingSeesNothingMovedYetAndWhetherTheSelectedModeIsRebbles() {
        val cases = rebbleModes.map { it to null } + rebbleModes.map { CactusSTTMode.RemoteOnly to it } +
            listOf(CactusSTTMode.RebbleOnly to CactusSTTMode.RebbleOnly)
        for ((selected, stashed) in cases) {
            val settings = MapSettings()
            stashed?.let { settings.putInt(STT_MODE_BEFORE_UPDATE_KEY, it.id) }
            val holder = holder(settings, speech(selected))
            val calls = mutableListOf<Boolean>()

            moveRebbleSpeechModesToLocal(settings, holder) { selectedWasRebble ->
                assertEquals(selected, holder.config.value.sttConfig.mode, "selected $selected, stash $stashed")
                assertEquals(stashed?.id, settings.getIntOrNull(STT_MODE_BEFORE_UPDATE_KEY), "selected $selected, stash $stashed")
                calls += selectedWasRebble
            }

            assertEquals(listOf(selected in rebbleModes), calls, "selected $selected, stash $stashed")
        }
    }

    @Test
    fun beforeMovingIsNotCalledWhenNothingMoves() {
        for (mode in CactusSTTMode.entries - rebbleModes.toSet()) {
            val settings = MapSettings()
            settings.putInt(STT_MODE_BEFORE_UPDATE_KEY, mode.id)
            val holder = holder(settings, speech(mode))

            moveRebbleSpeechModesToLocal(settings, holder) { error("called for $mode") }
        }
    }

    @Test
    fun anyOtherStashedModeIsLeftAlone() {
        for (mode in CactusSTTMode.entries - rebbleModes.toSet()) {
            val settings = MapSettings()
            settings.putInt(STT_MODE_BEFORE_UPDATE_KEY, mode.id)
            val holder = holder(settings, speech(CactusSTTMode.RemoteOnly))

            assertFalse(moveRebbleSpeechModesToLocal(settings, holder), "stash $mode")

            assertEquals(mode.id, settings.getInt(STT_MODE_BEFORE_UPDATE_KEY, -1), "stash $mode")
        }
    }
}
