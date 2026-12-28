package com.anopticlabs.gravel.pkjs

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class HmacWatchappIdsTest {
    private val appA = Uuid.parse("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")
    private val appB = Uuid.parse("1b2c3d4e-5f6a-4b7c-9d8e-0f1a2b3c4d5e")
    private val serial = "Q402445E027E"
    private val secret = ByteArray(32) { it.toByte() }

    private val ids = HmacWatchappIds { secret }

    @Test
    fun idsAre32LowercaseHexCharacters() {
        listOf(ids.watchId(appA, serial), ids.accountId(appA), ids.timelineId(appA)).forEach { id ->
            assertTrue(id.matches(Regex("[0-9a-f]{32}")), "not 32 lowercase hex: $id")
        }
    }

    @Test
    fun theSameInputsGiveTheSameId() {
        assertEquals(ids.watchId(appA, serial), ids.watchId(appA, serial))
        assertEquals(ids.accountId(appA), ids.accountId(appA))
        assertEquals(ids.timelineId(appA), ids.timelineId(appA))
    }

    @Test
    fun eachAppGetsItsOwnIds() {
        assertNotEquals(ids.watchId(appA, serial), ids.watchId(appB, serial))
        assertNotEquals(ids.accountId(appA), ids.accountId(appB))
        assertNotEquals(ids.timelineId(appA), ids.timelineId(appB))
    }

    @Test
    fun eachWatchGetsItsOwnWatchId() {
        assertNotEquals(ids.watchId(appA, serial), ids.watchId(appA, "Q402445FAYYY"))
    }

    @Test
    fun theThreeKindsDiffer() {
        val all = listOf(ids.watchId(appA, serial), ids.accountId(appA), ids.timelineId(appA))
        assertEquals(3, all.toSet().size, "kinds collide: $all")
    }

    @Test
    fun theSecretDecidesTheIds() {
        val other = HmacWatchappIds { ByteArray(32) { (it + 1).toByte() } }
        assertNotEquals(ids.watchId(appA, serial), other.watchId(appA, serial))
        assertNotEquals(ids.accountId(appA), other.accountId(appA))
        assertNotEquals(ids.timelineId(appA), other.timelineId(appA))
    }

    // Pins the signed bytes: changing them changes every ID apps already hold.
    @Test
    fun signsKindThenAppThenSerialSeparatedByZeroBytes() {
        fun expected(message: String) = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
            .doFinal(message.encodeToByteArray())
            .take(16).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

        assertEquals(expected("watch\u0000$appA\u0000$serial"), ids.watchId(appA, serial))
        assertEquals(expected("account\u0000$appA"), ids.accountId(appA))
        assertEquals(expected("timeline\u0000$appA"), ids.timelineId(appA))
    }
}
