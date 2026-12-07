package com.anopticlabs.gravel.rebble

import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import com.anopticlabs.gravel.locker.PbwDownloadGate
import com.anopticlabs.gravel.weather.weatherOfferDue
import com.russhwolf.settings.Settings
import coredevices.pebble.ui.WHATS_NEW_VERSION
import coredevices.util.CoreConfig
import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.SendingRequest
import io.ktor.client.plugins.api.createClientPlugin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlin.uuid.Uuid

fun rebbleDownloadNoticeTitle(appTitle: String) = "$appTitle needs the Rebble App Store"

const val REBBLE_DOWNLOAD_NOTICE_TEXT = "Its file downloads from Google's storage, and the Rebble App Store is " +
    "turned off. To download it, turn the store on in Settings > Apps > Configure Appstore Sources."

val REBBLE_DOWNLOAD_NOTIFICATION_ID = "rebble_download_notice".hashCode()

/** An app whose download was refused, as the notice names it. */
data class RefusedApp(val id: Uuid, val title: String)

/**
 * The notices refused downloads leave, kept in Settings: apps queue and the popup shows the newest; OK marks that app
 * noticed. An app is queued and notified only while neither queued nor noticed. Each notification goes out under one id,
 * so it names the last app queued, not always the one the popup shows, until the queue empties.
 */
class RebbleDownloadNotice(
    private val settings: Settings,
    private val notify: (title: String, text: String) -> Unit,
    private val cancelNotification: () -> Unit,
) {
    private val mutex = Mutex()
    private var queued: List<RefusedApp>? = null
    private val head by lazy { MutableStateFlow(readQueue().lastOrNull()) }

    /** The app the popup names now; null when no notice is owed. */
    val owedApp: StateFlow<RefusedApp?> get() = head

    private fun apps(): List<RefusedApp> = queued ?: readQueue().also { queued = it }

    suspend fun owe(appId: Uuid, appTitle: String) = mutex.withLock {
        if (appId.toString() in noticed() || apps().any { it.id == appId }) return@withLock
        save(apps() + RefusedApp(appId, appTitle))
        notify(rebbleDownloadNoticeTitle(appTitle), REBBLE_DOWNLOAD_NOTICE_TEXT)
    }

    /** OK on the popup for [appId]: that app is noticed and leaves the queue. */
    suspend fun dismiss(appId: Uuid) = mutex.withLock {
        if (apps().none { it.id == appId }) return@withLock
        settings.putString(NOTICED_KEY, (noticed() + appId.toString()).joinToString(","))
        save(apps().filter { it.id != appId })
        if (apps().isEmpty()) cancelNotification()
    }

    private fun noticed() = settings.getString(NOTICED_KEY, "").split(',').filter { it.isNotEmpty() }

    private fun save(apps: List<RefusedApp>) {
        settings.putString(QUEUE_KEY, Json.encodeToString(apps.map { listOf(it.id.toString(), it.title) }))
        queued = apps
        head.value = apps.lastOrNull()
    }

    private fun readQueue(): List<RefusedApp> = settings.getStringOrNull(QUEUE_KEY)
        ?.let { runCatching { Json.decodeFromString<List<List<String>>>(it) }.getOrNull() }
        ?.mapNotNull { entry ->
            val (id, title) = entry.takeIf { it.size == 2 } ?: return@mapNotNull null
            Uuid.parseOrNull(id)?.let { RefusedApp(it, title) }
        }
        .orEmpty()

    private companion object {
        const val NOTICED_KEY = "rebble_download_noticed_apps"
        const val QUEUE_KEY = "rebble_download_notice_queue"
    }
}

/** The owed notice waits for setup, What's New and the weather offer. */
fun rebbleDownloadNoticeDue(onboarded: Boolean, config: CoreConfig): Boolean =
    onboarded && config.lastSeenWhatsNewVersion >= WHATS_NEW_VERSION &&
        !weatherOfferDue(onboarded, config, WHATS_NEW_VERSION)

/** A store app's file on Google's storage or Rebble's servers downloads only while the built-in Rebble App Store is on. */
class RebbleStoreDownloadGate(
    private val store: RebbleStoreSwitch,
    private val notice: RebbleDownloadNotice,
) : PbwDownloadGate {
    override suspend fun mayDownload(url: String, appId: Uuid, title: String): Boolean {
        if (!isRebbleHosted(url) || store.isOn()) return true
        notice.owe(appId, title)
        return false
    }
}

/**
 * For the app's image loader: pictures from Rebble's servers or Google's storage are refused while the built-in Rebble
 * App Store is off, cached ones included. Apps installed from that store keep its picture links.
 */
class RebbleImageGate(private val store: RebbleStoreSwitch) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult =
        if (refuses(chain.request.data)) ErrorResult(null, chain.request, RebbleStoreOffException()) else chain.proceed()

    internal suspend fun refuses(data: Any): Boolean = isRebbleHosted(data.toString()) && !store.isOn()
}

/** For the image loader's HTTP client: [RebbleImageGate]'s rule for every request it sends, each redirect included. */
fun refuseRebblePictureHops(store: RebbleStoreSwitch): ClientPlugin<Unit> =
    createClientPlugin("RefuseRebblePictureHops") {
        on(SendingRequest) { request, _ ->
            if (isRebbleHosted(request.url.buildString()) && !store.isOn()) throw RebbleStoreOffException()
        }
    }
