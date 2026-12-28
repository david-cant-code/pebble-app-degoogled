package com.anopticlabs.gravel.pebblekit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CompanionListenerTest {
    private val declared = listOf("com.example.missing", "com.example.first", "com.example.second")

    private fun listener(vararg withListener: String, watchIdFor: (String) -> String? = { "id-for-$it" }) =
        companionListener(declared, hasListener = { it in withListener }, watchIdFor = watchIdFor, connect = { it })

    @Test
    fun onlyTheFirstCompanionWithAListenerIsConnectedUnderItsOwnIdentifier() {
        val listener = assertNotNull(listener("com.example.second", "com.example.first"))
        assertEquals(listOf("com.example.first"), listener.connector)
        assertEquals("id-for-com.example.first", listener.watchId)
    }

    @Test
    fun noInstalledCompanionMeansNoListener() {
        assertNull(listener())
    }

    @Test
    fun aCompanionWithoutAnIdentifierIsNotConnected() {
        val listener = listener("com.example.first", "com.example.second") { pkg ->
            "id".takeIf { pkg == "com.example.second" }
        }
        assertNull(listener)
    }
}
