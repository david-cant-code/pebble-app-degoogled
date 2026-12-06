package com.anopticlabs.gravel.app

import com.russhwolf.settings.Settings
import coredevices.coreapp.STT_MODE_BEFORE_UPDATE_KEY
import coredevices.util.CoreConfigHolder
import coredevices.util.models.CactusSTTMode

private val rebbleModes = setOf(CactusSTTMode.RebbleOnly, CactusSTTMode.RebbleFirst, CactusSTTMode.RebbleFallback)

/**
 * Moves a selected Rebble dictation mode, or a stashed RebbleFirst or RebbleFallback, to Local Only, drops a stashed
 * RebbleOnly (the model migration writes that stash beside a selected RebbleOnly), and says whether it changed
 * anything. Runs on every launch, before `runSttModelMigration`.
 */
internal fun moveRebbleSpeechModesToLocal(settings: Settings, coreConfigHolder: CoreConfigHolder): Boolean {
    var moved = false
    val config = coreConfigHolder.config.value
    if (config.sttConfig.mode in rebbleModes) {
        coreConfigHolder.update(config.copy(sttConfig = config.sttConfig.copy(mode = CactusSTTMode.LocalOnly)))
        moved = true
    }
    val stashed = settings.getIntOrNull(STT_MODE_BEFORE_UPDATE_KEY)?.let { CactusSTTMode.fromId(it) }
    if (stashed == CactusSTTMode.RebbleOnly) {
        settings.remove(STT_MODE_BEFORE_UPDATE_KEY)
        moved = true
    } else if (stashed in rebbleModes) {
        settings.putInt(STT_MODE_BEFORE_UPDATE_KEY, CactusSTTMode.LocalOnly.id)
        moved = true
    }
    return moved
}
