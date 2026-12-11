package com.anopticlabs.gravel.packets

import io.rebble.libpebblecommon.packets.AppFetchResponse
import io.rebble.libpebblecommon.packets.AppFetchResponseStatus.BUSY
import io.rebble.libpebblecommon.packets.AppFetchResponseStatus.INVALID_UUID
import io.rebble.libpebblecommon.packets.AppFetchResponseStatus.NO_DATA
import io.rebble.libpebblecommon.packets.AppFetchResponseStatus.START
import kotlin.test.Test
import kotlin.test.assertEquals

/** The status byte of the phone's answer to a watch's app fetch, against PebbleOS's values (cited in AppFetch.kt). */
class AppFetchStatusTest {
    @Test
    fun eachAnswerGoesOutAsTheByteTheWatchReadsForIt() {
        mapOf(START to 0x01, BUSY to 0x02, INVALID_UUID to 0x03, NO_DATA to 0x04).forEach { (status, byte) ->
            assertEquals(byte.toUByte(), AppFetchResponse(status).serialize().last(), status.name)
        }
    }
}
