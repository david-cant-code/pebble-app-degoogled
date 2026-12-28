package com.anopticlabs.gravel.install

import coredevices.pebble.PendingFirmwareSideload
import io.rebble.libpebblecommon.locker.PermissionSetting.FollowGlobal
import kotlinx.io.files.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SideloadInstallTextTest {
    private val app = PendingApp(
        file = Path("app.pbw"),
        title = "Clock",
        developer = "Dev",
        version = "1.2",
        watchface = false,
        replaces = null,
        network = FollowGlobal,
        location = FollowGlobal,
        permanentWatchId = null,
        companions = emptyList(),
        usesPebbleKit2 = false,
        classicPebbleKitOn = false,
        step = AppInstallStep.Confirm,
    )
    private val replacing = app.copy(replaces = InstalledApp("Old Clock", "1.0"))
    private val withCompanions = app.copy(companions = listOf("com.example.one", "com.example.two"), usesPebbleKit2 = true)

    @Test
    fun theFirstStepListsTheFilesValuesOnLinesOfTheirOwn() {
        assertEquals("Install this app?", appStepTitle(app))
        assertEquals("Install this watchface?", appStepTitle(app.copy(watchface = true)))
        assertEquals(
            "Name: Clock\nVersion: 1.2\nDeveloper: Dev\n\nGravel can't check where this file came from or who made it. " +
                "Only install files from sources you trust.",
            confirmStepText(app),
        )
        assertEquals(
            "Name: Clock\n\nGravel can't check where this file came from or who made it. Only install files from " +
                "sources you trust.",
            confirmStepText(app.copy(developer = "", version = "")),
        )
    }

    @Test
    fun aReplacementSaysWhichAppItReplaces() {
        assertEquals("Replace an app you have?", appStepTitle(replacing))
        assertEquals(
            "Installing this file replaces an app on your phone and watch.\n\nReplaces: Old Clock (version 1.0)\n" +
                "Name: Clock\nVersion: 1.2\nDeveloper: Dev\n\nGravel can't check who made the file. Only replace an app " +
                "with a file from a source you trust.",
            confirmStepText(replacing),
        )
        assertTrue("Replaces: Old Clock\n" in confirmStepText(app.copy(replaces = InstalledApp("Old Clock", null))))
    }

    @Test
    fun theSecondStepSaysWhereThePermissionsStart() {
        val step = app.copy(step = AppInstallStep.Permissions)
        assertEquals("Access for this app", appStepTitle(step))
        assertEquals(
            "If this app runs code inside Gravel (some watchfaces and apps do, to fetch things like weather), these " +
                "control what that code can reach. They start at your defaults. You can change them later on the " +
                "app's page.",
            permissionStepText(step),
        )
        assertTrue("They start at what the app it replaces has now." in permissionStepText(replacing))
    }

    @Test
    fun theThirdStepListsTheCompanionsOrSaysClassicPebbleKitIsOn() {
        val pebbleKit2 =
            "This file names these apps on your phone as its companions:\n\n• com.​example.​one\n" +
                "• com.​example.​two\n\nWhile PebbleKit 2 is on (Settings > Apps > Watch App Permissions), " +
                "a named app installed on this phone can exchange data with this app, start and stop it, and add and " +
                "remove its timeline pins. It can also see which watchface or app is running on your watch, and the " +
                "watch model and firmware. Gravel trusts every app this file names. To block all of them, turn " +
                "PebbleKit 2 off."
        assertEquals("Companion apps", appStepTitle(withCompanions.copy(step = AppInstallStep.Companions)))
        assertEquals(pebbleKit2, companionStepText(withCompanions))
        assertEquals(
            pebbleKit2 + "\n\nClassic PebbleKit is also on, so any app on your phone can start or stop this app.",
            companionStepText(withCompanions.copy(classicPebbleKitOn = true)),
        )
        val classic = app.copy(classicPebbleKitOn = true, step = AppInstallStep.Companions)
        assertEquals("Apps on your phone", appStepTitle(classic))
        assertEquals(
            "Classic PebbleKit is on (Settings > Apps > Watch App Permissions). While it's on, any app on your phone " +
                "can receive what this app sends from the watch, send messages to it, and start or stop it.",
            companionStepText(classic),
        )
    }

    @Test
    fun theThirdStepListsTenCompanionsThenCountsTheRest() {
        val text = companionStepText(withCompanions.copy(companions = (1..12).map { "app$it" }))
        assertTrue("• app10\nand 2 more\n\n" in text, text)
        assertFalse("app11" in text)
    }

    @Test
    fun theConfirmButtonSaysInstallOnTheLastStep() {
        assertEquals("Next", appStepConfirmLabel(app))
        assertEquals("Install", appStepConfirmLabel(app.copy(step = AppInstallStep.Permissions)))
        assertEquals("Next", appStepConfirmLabel(withCompanions.copy(step = AppInstallStep.Permissions)))
        assertEquals("Next", appStepConfirmLabel(app.copy(classicPebbleKitOn = true, step = AppInstallStep.Permissions)))
        assertEquals("I understand", appStepConfirmLabel(withCompanions.copy(step = AppInstallStep.Companions)))
    }

    @Test
    fun theLanguagePackStepListsTheFileAndTheWatch() {
        assertEquals(
            "File: fr-​CA_​v2.​pbl\nWatch: Time 2\n\nGravel can't check who made the file. Only install " +
                "language packs from sources you trust.",
            languagePackText(PendingLanguagePack(Path("fr-CA_v2.pbl"), "fr-CA_v2.pbl", LanguageWatch("watch-1", "Time 2"))),
        )
    }

    @Test
    fun aWaitingFirmwareFileIsAskedAboutOnlyOnceNoStepsAreOpen() {
        val firmware = PendingFirmwareSideload(Path("fw.pbz"), "fw.pbz")
        assertEquals(firmware, firmwareDialogToShow(firmware, null))
        assertNull(firmwareDialogToShow(firmware, app))
        assertNull(firmwareDialogToShow(null, null))
    }
}
