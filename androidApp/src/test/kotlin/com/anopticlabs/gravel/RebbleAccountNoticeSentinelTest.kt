package com.anopticlabs.gravel

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The Rebble account notice's wiring, checked as source text over the code lines of [MainKotlin.files]:
 * `CommonAppDelegate.init()` owes it from the speech move's and the sign-in removal's callbacks and announces it after
 * the model migration, in a block that first joins the sign-in removal; the app root shows it before the refused-download
 * notice; that notice and the two speech-model prompts wait while it is owed; its popup is due through
 * `rebbleAccountNoticeDue` and selects the model it offers when the download is scheduled and again before closing, with
 * no callback that clears it; Koin binds it with its own notification.
 */
class RebbleAccountNoticeSentinelTest {

    private fun code(path: String): String {
        assertTrue(path in MainKotlin.files, "$path is gone")
        return MainKotlin.codeLines(path).joinToString("\n") { it.value }
    }

    @Test
    fun launchOwesTheNoticeBeforeMovingOrDeletingAndAnnouncesItAfterBoth() {
        val init = code(DELEGATE).substringAfter("    fun init() {", "").substringBefore("\n    }\n")
        val move = init.indexOf(
            "\n        if (moveRebbleSpeechModesToLocal(settings, coreConfigHolder) { rebbleAccountNotice.owe(speech = it) }) {",
        )
        val removal = init.indexOf(
            "\n        val signInRemoval = GlobalScope.launch(Dispatchers.Default) {\n            val copiesGone = " +
                "removeRebbleSignIn(settings, beforeDeleting = { rebbleAccountNotice.owe(signIn = true) }) {",
        )
        val migration = init.indexOf("\n        initLocalSttModels()\n")
        val announce = init.indexOf(
            "\n        GlobalScope.launch(Dispatchers.Default) {\n            signInRemoval.join()\n" +
                "            if (rebbleAccountNotice.owed.value != null) {\n" +
                "                val mode = coreConfigHolder.config.value.sttConfig.mode\n" +
                "                rebbleAccountNotice.announce(localSpeechNow(coreConfigHolder, cactusModelPathProvider), mode)\n",
        )
        assertTrue(move >= 0, "init() no longer owes the notice from the speech move")
        assertTrue(removal > move, "init() no longer owes the notice from the sign-in removal, after the move")
        assertTrue(migration > removal, "init() runs the model migration before the sign-in removal starts")
        assertTrue(announce > migration, "init() announces the notice before the migration or without joining the removal")
    }

    @Test
    fun theAppRootShowsItBeforeTheRefusedDownloadNotice() {
        val root = code(APP)
        val account = root.indexOf("\n            RebbleAccountNoticeDialog()\n")
        assertTrue(account >= 0, "the app root no longer shows the notice")
        assertTrue(root.indexOf("\n            RebbleDownloadNoticeDialog()\n") > account, "the refused-download notice comes first")
    }

    @Test
    fun theRefusedDownloadNoticeWaitsWhileItIsOwed() {
        val dialog = code(DOWNLOAD_DIALOG)
        assertTrue("    val accountOwed by accountNotice.owed.collectAsState()\n" in dialog)
        assertTrue("\n    if (accountOwed != null) return\n" in dialog)
    }

    @Test
    fun theSpeechModelPromptsWaitWhileItIsOwed() {
        val update = code(UPDATE_PROMPT)
        assertTrue("    val rebbleAccountOwed by rebbleAccountNotice.owed.collectAsState()\n" in update)
        assertTrue("\n    if (!needsUpdate || target == null) return\n    if (rebbleAccountOwed != null) return\n" in update)
        val nudge = code(NUDGE_PROMPT)
        assertTrue("    val rebbleAccountOwed by rebbleAccountNotice.owed.collectAsState()\n" in nudge)
        assertTrue("\n    val current = nudge ?: return\n    if (rebbleAccountOwed != null) return\n" in nudge)
    }

    @Test
    fun thePopupWaitsForTheAnnouncementAndKeepsTheModelItOffersSelected() {
        val dialog = code(ACCOUNT_DIALOG)
        assertTrue(
            "\n    val due = shown != null && rebbleAccountNoticeDue(ready, settings.getBoolean(SHOWN_ONBOARDING, false), config)\n" in dialog,
        )
        assertTrue("\n    val shown = found?.shownFor(config.sttConfig.mode)\n" in dialog)
        assertTrue("\n    if (!due || shown == null) return\n" in dialog)
        // The call ends after onInstalled: no callback clears the selection when a download ends without installing.
        assertTrue(
            Regex(
                """rememberModelDownloadFlow\(\s*key = offer\?\.slug,\s*onStarted = \{ offer\?\.let \{ select\(it\.slug\) } },\s*""" +
                    """onInstalled = \{ slug ->\s*select\(slug\)\s*notice\.close\(\)\s*},\s*\)""",
            ).containsMatchIn(dialog),
            "the download no longer selects the model when scheduled and again before closing, or now clears it",
        )
        assertTrue("\n        onOk = notice::close,\n" in dialog && "\n        onCancel = download::cancel,\n" in dialog)
        assertTrue("modelName = null" !in dialog, "the popup clears the selected model somewhere")
        assertTrue(
            Regex("""fun select\(slug: String\) \{\s*val now = configHolder\.config\.value\s*""" +
                """configHolder\.update\(now\.copy\(sttConfig = now\.sttConfig\.copy\(modelName = slug\)\)\)\s*}""").containsMatchIn(dialog),
        )
    }

    @Test
    fun koinBindsItWithItsOwnNotification() {
        val module = code(UTIL_MODULE)
        assertTrue("notify = { title, text -> notifyLocal(context, REBBLE_ACCOUNT_NOTIFICATION_ID, title, text) }," in module)
        assertTrue("cancelNotification = { cancelNotifyLocal(context, REBBLE_ACCOUNT_NOTIFICATION_ID) }," in module)
    }

    private companion object {
        const val DELEGATE = "composeApp/src/commonMain/kotlin/coredevices/coreapp/CommonAppDelegate.kt"
        const val APP = "composeApp/src/commonMain/kotlin/coredevices/coreapp/ui/App.kt"
        const val UTIL_MODULE = "composeApp/src/commonMain/kotlin/coredevices/coreapp/di/utilModule.kt"
        const val DOWNLOAD_DIALOG = "composeApp/src/commonMain/kotlin/com/anopticlabs/gravel/rebble/RebbleDownloadNoticeDialog.kt"
        const val NUDGE_PROMPT = "composeApp/src/commonMain/kotlin/coredevices/coreapp/ui/SttSpeedNudgePrompt.kt"
        const val UPDATE_PROMPT = "composeApp/src/commonMain/kotlin/coredevices/coreapp/ui/SttModelUpdatePrompt.kt"
        const val ACCOUNT_DIALOG = "composeApp/src/commonMain/kotlin/com/anopticlabs/gravel/rebble/RebbleAccountNoticeDialog.kt"
    }
}
