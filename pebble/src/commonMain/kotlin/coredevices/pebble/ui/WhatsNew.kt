package coredevices.pebble.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.anopticlabs.gravel.pkjs.PERMANENT_WATCH_ID
import io.rebble.libpebblecommon.voice.PEBBLE_FW_TRANSCRIPTION_TIMEOUT

/**
 * Fork: the current "What's New" changelog revision. Bump this by one, and prepend an
 * entry to [whatsNewEntries], whenever there is something worth announcing to existing
 * users on update. The popup auto-shows once per user per bump (`WhatsNewDialog` in
 * composeApp) and can be reopened any time from Settings > About.
 */
const val WHATS_NEW_VERSION = 16

/** A single announced change: a short heading and a paragraph of body. */
data class WhatsNewEntry(val title: String, val body: String)

/**
 * Newest first, one entry per revision bump (WhatsNewTest pins that convention).
 * Kept deliberately small: this is a "what changed for you" notice, not a full
 * changelog (that lives in git history and the repo docs).
 */
val whatsNewEntries: List<WhatsNewEntry> = listOf(
    WhatsNewEntry(
        title = "Each app gets its own watch ID",
        body = "Watchfaces and apps can ask for an ID for your watch. Until now they got a permanent " +
            "one made from your watch's serial number: the same on every phone, and shared by all of " +
            "a developer's apps from the app store. Each app now gets its own random ID instead, so " +
            "that ID no longer links a developer's apps together. It moves to a new phone only with a " +
            "backup or a phone-to-phone transfer. An app with internet access on can still recognize " +
            "you by what it saves itself.\n\nBecause the ID changed, an app may treat your watch as a " +
            "new one and ask you to set it up or sign in again, and settings kept on a developer's " +
            "servers may not come back. If that happens, the app's page in the Apps tab has a new switch, " +
            "$PERMANENT_WATCH_ID, that gives that one app its previous ID back. It might fix the app, " +
            "and it weakens your privacy, so it's off unless you turn it on.",
    ),
    WhatsNewEntry(
        title = "Index 01 ring support (early beta)",
        body = "Gravel can now pair a Pebble Index 01 ring and bring its recordings into the " +
            "Notebook, the same way as recordings from the Notebook watch app. To pair, open the " +
            "Devices tab, tap the add button, choose Add Index 01 and press the ring's button. The " +
            "first sync brings in the recordings still on the ring, and new ones come in as the " +
            "ring syncs after that. The ring's entry on the Devices tab shows its sync status. It " +
            "works without Index AI or Core's cloud. Firmware updates for the ring aren't " +
            "supported yet.",
    ),
    WhatsNewEntry(
        title = "Notebook (early beta)",
        body = "Record a note or a reminder from your watch with the new Notebook watch app, " +
            "which Gravel offers to install, or from the Notebook tab. Recording needs a phone " +
            "whose processor can run the AI models; other phones get typed notes and reminders. " +
            "The AI runs on this phone: Whisper turns your words into text (or your own " +
            "transcription server, if you set one up), and a local language model titles each " +
            "note and writes each reminder's message. Reminder times come from deterministic " +
            "rules: a time they're unsure of is set to your default and marked for you to check, " +
            "and a notice shows the time a spoken reminder was set for. Reminder notices can show " +
            "their text on the lock screen and on the watch. Spotting a spoken reminder and " +
            "reading its time work only in English for now; reminders you type can be in any " +
            "language. Contributions for other languages are welcome on GitHub.",
    ),
    WhatsNewEntry(
        title = "Your transcription server and mobile data",
        body = "Settings > AI > Speech Recognition has two new switches for a self-hosted " +
            "transcription server. With Use the Server on Mobile Data off, audio goes to your " +
            "server only while this phone is using Wi-Fi that isn't marked metered. If a server " +
            "was already set up when you updated, the switch starts on, so nothing changes until " +
            "you turn it off; otherwise it starts off. Flaky Network Mode, in Server (with Local " +
            "Fallback) and Local (with Server Fallback) once this phone has a speech model, " +
            "transcribes watch dictation on this phone instead of your server, for connections " +
            "that can't get the words back within the watch's " +
            "${PEBBLE_FW_TRANSCRIPTION_TIMEOUT.inWholeSeconds} seconds.",
    ),
    WhatsNewEntry(
        title = "Steps and heart rate sync again",
        body = "PebbleOS 4.39.0 and 4.40.0 send a watch's steps and heart rate in a newer " +
            "format that Gravel could not read, so that data stopped arriving from watches " +
            "on those versions. Gravel reads the newer format now. Steps and heart rate " +
            "missed before this update are not able to be recovered.",
    ),
    WhatsNewEntry(
        title = "PebbleOS updates follow Core's changelog",
        body = "For Core watches, Gravel now offers the newest PebbleOS version on Core's public " +
            "changelog that has a build for the watch, instead of choosing from GitHub releases " +
            "by their age. To pick another build newer than the watch's firmware, open Settings " +
            "> About > Choose a PebbleOS build, or tap the update button on the Devices tab when " +
            "an update is offered; builds not on the changelog are marked. The update " +
            "notification no longer has an Update Now button. For a Core watch, tapping it opens " +
            "that list, or the Devices tab when the watch is not connected or Gravel has " +
            "restarted since.",
    ),
    WhatsNewEntry(
        title = "The UDP block is back where name lookups allow it",
        body = "Each time it starts, Gravel now checks whether the phone's name lookups can " +
            "still reach the system resolver with the UDP block on, and turns the block on " +
            "only where they can. Where it is on, web pages inside Gravel again have no " +
            "HTTP/3 or WebRTC over UDP. On LineageOS, systems built on it, and CalyxOS, " +
            "name lookups need a UDP socket, and on Android 9 and older Gravel cannot run " +
            "the check, so the block stays off there. On those phones, with Android System " +
            "WebView 152 or newer, a new switch in Settings > Apps > Watch App Permissions, on " +
            "by default, lets watchfaces and apps with internet access turned off still run " +
            "their code inside Gravel. Their real-time connections (the kind video calls use) " +
            "then depend on a single layer, in that WebView, instead of two; turn the switch " +
            "off to stop that code from running. With an older WebView, that code does not " +
            "run, as before.",
    ),
    WhatsNewEntry(
        title = "The UDP block is off for now",
        body = "Gravel 0.3.1 closed right after opening on LineageOS and systems built on " +
            "it, because its new UDP block also stopped the phone's name lookups there. " +
            "This version turns the UDP block off on every phone until Gravel can tell " +
            "where it stops name lookups. While it is off, a watchface or app with " +
            "internet access turned off does not run its code inside Gravel at all, and " +
            "web pages inside Gravel have HTTP/3 and WebRTC over UDP again.",
    ),
    WhatsNewEntry(
        title = "Internet access off covers more than web requests",
        body = "With internet access turned off for a watchface or app, Gravel already " +
            "refused the web requests of the code it runs. Connections that are not web " +
            "requests, WebRTC for example, now have two layers of their own: Gravel " +
            "blocks UDP sockets in its own process, and an app with internet access off " +
            "runs in a sandboxed page set to allow no connections. Web pages inside " +
            "Gravel lose HTTP/3 and WebRTC over UDP as a result. Changing the setting " +
            "restarts the app's session. Also, Android 17 began permitting plain-HTTP " +
            "connections to services on the phone itself; Gravel denies those again, as " +
            "it does all other plain HTTP.",
    ),
    WhatsNewEntry(
        title = "Companion apps are now your choice",
        body = "Apps made for the original Pebble phone app talk to watchapps through " +
            "classic PebbleKit, which broadcasts what any watchapp or watchface sends " +
            "from the watch to every app on your phone that listens. That is now off by " +
            "default. If a companion app of yours stops receiving watch data, turn it " +
            "back on in Settings > Apps > Watch App Permissions. The newer PebbleKit 2, " +
            "which only reaches apps a watchapp names, stays on and has its own switch. " +
            "Notifications, replies and dictation are not affected.",
    ),
    WhatsNewEntry(
        title = "A safer speech engine",
        body = "The speech engine that transcribes your dictation now runs in an isolated " +
            "process of its own, with no permissions, so a flaw reached through a speech " +
            "model stays contained to that process.",
    ),
    WhatsNewEntry(
        title = "Faster dictation, working in the background, and your own server",
        body = "Speech recognition is optimized: the engine now uses the cores your phone " +
            "actually gives it, and the model picker measures your phone, shows what " +
            "each model costs, and offers a smaller one if needed for your device. " +
            "Dictation with Gravel in the background or the screen locked, which used " +
            "to fail on some phones, now works. And you can connect Gravel to your own " +
            "self-hosted transcription server over https in Settings > AI > Speech " +
            "Recognition; nothing is sent unless you set one up.",
    ),
    WhatsNewEntry(
        title = "Pictures on your wrist, and a store of your choosing",
        body = "Notification images and album art now go to the watch when it asks for " +
            "them, podcasts get seek instead of skip, and the weather app shows tomorrow " +
            "hour by hour. You can add your own app store source in Settings; it is " +
            "fetched only after you confirm it, with no account token and no search " +
            "traffic. Firmware opened from a file now asks before installing.",
    ),
    WhatsNewEntry(
        title = "Store search that waits for you",
        body = "Searching the store now runs when you tap search, not while you type, " +
            "so the store's search provider only ever sees what you submit, " +
            "and it is asked not to keep analytics about it. Your own watchfaces and " +
            "apps still filter as you type.",
    ),
    WhatsNewEntry(
        title = "Changelogs and help that open properly",
        body = "\"What's new in the app\" in Settings > About now shows Gravel's own " +
            "changes (this notice), any time you want to reread it. PebbleOS release " +
            "notes and the help centre open in your browser, replacing an in-app view " +
            "that refused to load those pages.",
    ),
    WhatsNewEntry(
        title = "Control what watchfaces and apps can reach",
        body = "Watchfaces and apps can run code inside Gravel that uses the internet and " +
            "your location. You can now turn that off, for everything or per app, in " +
            "Settings > Apps > Watch App Permissions. It starts off for apps you already " +
            "had installed; turn it on for the ones you trust.",
    ),
)

/**
 * The What's-new popup, shared by the update-triggered notice (`WhatsNewDialog` in
 * composeApp) and the Settings > About entry. [requireExplicitAck] disables
 * tap-outside and back dismissal so the update notice cannot be swallowed by a
 * stray tap; the on-demand path passes false and dismisses normally. [onClose]
 * runs on any close and is where callers stamp the revision as seen.
 */
@Composable
fun WhatsNewPopup(requireExplicitAck: Boolean, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = { if (!requireExplicitAck) onClose() },
        title = { Text("What's new") },
        text = {
            // Scrolls because the list accumulates an entry per revision and the
            // on-demand path shows the full history.
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                whatsNewEntries.forEach { entry ->
                    Column {
                        Text(
                            entry.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(entry.body, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) { Text("Got it") }
        },
    )
}
