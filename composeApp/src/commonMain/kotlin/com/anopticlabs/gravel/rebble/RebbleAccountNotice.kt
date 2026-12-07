package com.anopticlabs.gravel.rebble

import com.russhwolf.settings.Settings
import coredevices.util.CoreConfig
import coredevices.util.models.CactusSTTMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

const val REBBLE_ACCOUNT_NOTICE_TITLE = "Rebble sign-in and dictation are gone"

private const val GONE = "Gravel no longer signs in to Rebble or offers Rebble dictation."
private const val SIGN_IN_DELETED = "Gravel deleted the Rebble sign-in data stored on this phone."
private const val MOVED_TO_LOCAL = "Your speech recognition setting was a Rebble option, so it is now Local Only, " +
    "which turns speech into text on this phone."
private const val NEEDS_MODEL = "Local Only needs a voice model, which this phone doesn't have yet, so watch " +
    "dictation won't work until one is downloaded."
private const val CANNOT_RUN_LOCAL = "This phone can't run Local Only, so watch dictation won't work until you set " +
    "up your own transcription server under Self-hosted Server in Settings > AI > Speech Recognition and choose " +
    "Server Only there."
private const val STORE_OFF = "The Rebble App Store is off, and it now works without signing in. To turn it on, go " +
    "to Settings > Apps > Configure Appstore Sources. It runs on Google Cloud, so Gravel shows what Google gets " +
    "before the store turns on."

fun rebbleAccountNoticeDownload(sizeInMB: Int) = "Download the one recommended for this phone ($sizeInMB MB) now, or " +
    "later in Settings > AI > Speech Recognition > Manage Offline Models."

const val REBBLE_ACCOUNT_NOTIFICATION_DOWNLOAD = "Tap this notification to download one."

const val REBBLE_ACCOUNT_NOTICE_DOWNLOADING = "Downloading the voice model. This may take a few minutes."

val REBBLE_ACCOUNT_NOTIFICATION_ID = "rebble_account_notice".hashCode()

/** What an update found: stored Rebble sign-in data, and a selected Rebble dictation mode. */
data class RebbleAccountFindings(val signIn: Boolean, val speech: Boolean) {
    /** What the notice says with [mode] selected: the dictation part only while that is still Local Only. */
    fun shownFor(mode: CactusSTTMode) = copy(speech = speech && mode == CactusSTTMode.LocalOnly)
}

/** Whether Local Only works on this phone now, which picks the dictation sentences. */
enum class LocalSpeech { Ready, NeedsModel, Unsupported }

fun localSpeech(whisperSupported: Boolean, selectedModelInstalled: Boolean): LocalSpeech = when {
    !whisperSupported -> LocalSpeech.Unsupported
    selectedModelInstalled -> LocalSpeech.Ready
    else -> LocalSpeech.NeedsModel
}

/**
 * The popup waits for [RebbleAccountNotice.announce] in this process and for what the refused-download one waits for.
 */
fun rebbleAccountNoticeDue(ready: Boolean, onboarded: Boolean, config: CoreConfig) =
    ready && rebbleDownloadNoticeDue(onboarded, config)

fun offersDownload(shown: RebbleAccountFindings, local: LocalSpeech) = shown.speech && local == LocalSpeech.NeedsModel

/** [download] ends the dictation paragraph when Local Only still needs a model; null leaves it out. */
fun rebbleAccountNoticeText(found: RebbleAccountFindings, local: LocalSpeech, download: String?): String {
    val speech = when {
        !found.speech -> null
        local == LocalSpeech.Ready -> MOVED_TO_LOCAL
        local == LocalSpeech.Unsupported -> "$MOVED_TO_LOCAL $CANNOT_RUN_LOCAL"
        else -> listOfNotNull(MOVED_TO_LOCAL, NEEDS_MODEL, download).joinToString(" ")
    }
    return listOfNotNull(if (found.signIn) "$GONE $SIGN_IN_DELETED" else GONE, speech, STORE_OFF).joinToString("\n\n")
}

/**
 * The one-time notice for an update that found Rebble sign-in data or a Rebble dictation mode, kept in Settings apart
 * from the data it reports: owed from [owe] until [close], and [owe] adds nothing once [close] has recorded it.
 * [announce] asks for its notification while the notice is owed, unless its record says it already asked, and makes it
 * [ready] to show in this process.
 */
class RebbleAccountNotice(
    private val settings: Settings,
    private val notify: (title: String, text: String) -> Unit,
    private val cancelNotification: () -> Unit,
) {
    private val state by lazy { MutableStateFlow(read()) }

    private val announced = MutableStateFlow(false)

    /** What the notice reports; null when none is owed. */
    val owed: StateFlow<RebbleAccountFindings?> get() = state

    /** Whether [announce] ran in this process. */
    val ready: StateFlow<Boolean> get() = announced

    /** Call before the found data is moved or deleted. Adds to what is owed; nothing once the notice was closed. */
    fun owe(signIn: Boolean = false, speech: Boolean = false) = state.update {
        if (settings.getBoolean(CLOSED_KEY, false)) return@update null
        settings.putBoolean(OWED_KEY, true)
        if (signIn) settings.putBoolean(SIGN_IN_KEY, true)
        if (speech) settings.putBoolean(SPEECH_KEY, true)
        read()
    }

    /**
     * Call once what the notice reports is done. While the notice is owed, asks for the notification unless its record
     * says it already asked, then marks the notice [ready], so the popup and its OK come after that request.
     */
    fun announce(local: LocalSpeech, mode: CactusSTTMode) {
        val found = state.value
        if (found != null && !settings.getBoolean(NOTIFIED_KEY, false)) {
            val text = rebbleAccountNoticeText(found.shownFor(mode), local, REBBLE_ACCOUNT_NOTIFICATION_DOWNLOAD)
            // Ordering: posted before NOTIFIED is written, so a process end between the two posts it again.
            notify(REBBLE_ACCOUNT_NOTICE_TITLE, text)
            settings.putBoolean(NOTIFIED_KEY, true)
        }
        announced.value = true
    }

    fun close() {
        // Ordering: CLOSED is written before the state clears; owe() checks it inside its update.
        settings.putBoolean(CLOSED_KEY, true)
        listOf(OWED_KEY, SIGN_IN_KEY, SPEECH_KEY, NOTIFIED_KEY).forEach { settings.remove(it) }
        state.value = null
        cancelNotification()
    }

    private fun read(): RebbleAccountFindings? =
        if (settings.getBoolean(CLOSED_KEY, false) || !settings.getBoolean(OWED_KEY, false)) null
        else RebbleAccountFindings(settings.getBoolean(SIGN_IN_KEY, false), settings.getBoolean(SPEECH_KEY, false))

    private companion object {
        const val OWED_KEY = "rebble_account_notice_owed"
        const val SIGN_IN_KEY = "rebble_account_notice_sign_in"
        const val SPEECH_KEY = "rebble_account_notice_speech"
        const val NOTIFIED_KEY = "rebble_account_notice_notified"
        const val CLOSED_KEY = "rebble_account_notice_closed"
    }
}
