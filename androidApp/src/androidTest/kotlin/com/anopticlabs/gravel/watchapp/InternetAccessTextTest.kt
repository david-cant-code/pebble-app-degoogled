package com.anopticlabs.gravel.watchapp

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import coredevices.pebble.ui.WatchappPermissionControls
import org.junit.Rule
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * An app page's controls say what internet access lets the app's developer do.
 *
 * Run with:
 * adb shell am instrument -w -r -e class \
 *   com.anopticlabs.gravel.watchapp.InternetAccessTextTest \
 *   com.anopticlabs.gravel.test/androidx.test.runner.AndroidJUnitRunner
 */
class InternetAccessTextTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theControlsSayTheDeveloperCanRecognizeYou() {
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) { WatchappPermissionControls(Uuid.random()) }
        }
        compose.onNodeWithText(
            "With internet on, the app can send its developer anything it has saved, so the developer can recognize you " +
                "each time the app connects.",
            substring = true,
        ).performScrollTo().assertIsDisplayed()
    }
}
