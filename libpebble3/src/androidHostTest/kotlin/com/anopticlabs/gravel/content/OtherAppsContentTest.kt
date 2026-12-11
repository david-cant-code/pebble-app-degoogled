package com.anopticlabs.gravel.content

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OtherAppsContentTest {
    private val own = setOf("com.anopticlabs.gravel.fileprovider", "com.anopticlabs.gravel.androidx-startup")

    @Test
    fun acceptsAnotherAppsContentLink() {
        assertTrue(isOtherAppsContentUri("content", "media", own))
        assertTrue(isOtherAppsContentUri("content", "10@com.example.files", own))
    }

    @Test
    fun refusesOwnProvidersWithOrWithoutAUserPrefix() {
        assertFalse(isOtherAppsContentUri("content", "com.anopticlabs.gravel.fileprovider", own))
        assertFalse(isOtherAppsContentUri("content", "0@com.anopticlabs.gravel.fileprovider", own))
        assertFalse(isOtherAppsContentUri("content", "1@2@com.anopticlabs.gravel.androidx-startup", own))
    }

    @Test
    fun refusesOwnProvidersInAnyLetterCase() {
        assertFalse(isOtherAppsContentUri("content", "COM.ANOPTICLABS.GRAVEL.FILEPROVIDER", own))
        assertFalse(isOtherAppsContentUri("content", "0@com.AnopticLabs.gravel.fileProvider", own))
    }

    @Test
    fun refusesOtherSchemesAndMissingAuthorities() {
        listOf("file", "http", "android.resource", null).forEach { assertFalse(isOtherAppsContentUri(it, "media", own), "$it") }
        assertFalse(isOtherAppsContentUri("content", null, own))
        assertFalse(isOtherAppsContentUri("content", "", own))
        assertFalse(isOtherAppsContentUri("content", "7@", own))
    }
}
