package com.anopticlabs.gravel.dictation

import coredevices.pebble.services.NullTranscriptionProvider
import io.rebble.libpebblecommon.voice.TranscriptionResult
import io.rebble.libpebblecommon.voice.VoiceEncoderInfo
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Gravel passes NullTranscriptionProvider as the dictation router's Rebble leg. */
@OptIn(ExperimentalUnsignedTypes::class)
class NullTranscriptionProviderTest {
    @Test
    fun itServesNoSession() = runTest {
        assertFalse(NullTranscriptionProvider().canServeSession())
    }

    @Test
    fun itAnswersDisabled() = runTest {
        val session = VoiceEncoderInfo.Speex(sampleRate = 16_000, version = "1.2", bitRate = 16_800, bitstreamVersion = 4, frameSize = 320)

        assertEquals(TranscriptionResult.Disabled, NullTranscriptionProvider().transcribe(session, flowOf(ubyteArrayOf(1u)), isNotificationReply = false))
    }
}
