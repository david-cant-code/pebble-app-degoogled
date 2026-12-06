package com.anopticlabs.gravel.dictation

import coredevices.pebble.services.NullTranscriptionProvider
import coredevices.pebble.services.RebbleAsrService
import coredevices.pebble.services.RebbleAsrTranscription
import coredevices.pebble.services.STTRouter
import io.rebble.libpebblecommon.voice.TranscriptionProvider
import org.junit.Test
import org.koin.mp.KoinPlatform
import kotlin.test.assertIs
import kotlin.test.assertNull

/** Rebble dictation is unplugged in the running app's graph, which the host-side sentinel can only read as source. */
class RebbleSpeechGraphTest {
    @Test
    fun theGraphHasNoRebbleSpeechClient() {
        val koin = KoinPlatform.getKoin()
        assertNull(koin.getOrNull<RebbleAsrService>())
        assertNull(koin.getOrNull<RebbleAsrTranscription>())
    }

    @Test
    fun theWatchDictationRoutersRebbleLegIsTheNullProvider() {
        val router = assertIs<STTRouter>(KoinPlatform.getKoin().get<TranscriptionProvider>())
        val leg = STTRouter::class.java.getDeclaredField("rebble").apply { isAccessible = true }.get(router)
        assertIs<NullTranscriptionProvider>(leg)
    }
}
