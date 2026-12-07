package com.anopticlabs.gravel.rebble

import coil3.toUri
import com.russhwolf.settings.MapSettings
import coredevices.database.AppstoreSource
import coredevices.database.AppstoreSourceDao
import coredevices.pebble.services.INITIAL_APPSTORE_SOURCES
import coredevices.pebble.ui.WHATS_NEW_VERSION
import coredevices.util.CoreConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondOk
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class RebbleStoreDownloadsTest {
    private val googleLink = "https://storage.googleapis.com/rebble-pbws/pbw/6b0c1e0cd0da320009f239ac.pbw"
    private val weatherFace = RefusedApp(Uuid.random(), "Weather Face")
    private val timer = RefusedApp(Uuid.random(), "Timer")
    private val settings = MapSettings()
    private val notified = mutableListOf<Pair<String, String>>()
    private var cancelled = 0
    private val notice = RebbleDownloadNotice(settings, { title, text -> notified += title to text }, { cancelled++ })

    private fun switch(on: Boolean): RebbleStoreSwitch {
        val acknowledgement = RebbleStoreAcknowledgement(MapSettings()).apply { record() }
        return RebbleStoreSwitch(Sources(INITIAL_APPSTORE_SOURCES.last().copy(id = 2, enabled = on)), acknowledgement)
    }

    @Test
    fun theApprovedTextsAreUnchanged() {
        assertEquals("Weather Face needs the Rebble App Store", rebbleDownloadNoticeTitle("Weather Face"))
        assertEquals(
            "Its file downloads from Google's storage, and the Rebble App Store is turned off. To download it, turn " +
                "the store on in Settings > Apps > Configure Appstore Sources.",
            REBBLE_DOWNLOAD_NOTICE_TEXT,
        )
        assertEquals("Turn on the Rebble App Store?", REBBLE_STORE_TURN_ON_TITLE)
        assertEquals(
            "The Rebble App Store runs on Google Cloud. Its pages and images come from Rebble's servers there, and " +
                "its app files download straight from Google's storage, so each download gives Google your IP address " +
                "and which app it is. Gravel downloads an app when you install it, and may download it again later if " +
                "the copy on your phone is gone.",
            REBBLE_STORE_TURN_ON_TEXT,
        )
    }

    @Test
    fun aDownloadFromGoogleStorageIsRefusedWhileTheStoreIsOffAndOwesTheNotice() = runTest {
        val gate = RebbleStoreDownloadGate(switch(on = false), notice)
        assertFalse(gate.mayDownload(googleLink, weatherFace.id, weatherFace.title))
        assertEquals(weatherFace, notice.owedApp.value)
        assertEquals(listOf(rebbleDownloadNoticeTitle("Weather Face") to REBBLE_DOWNLOAD_NOTICE_TEXT), notified)
    }

    @Test
    fun aDownloadFromRebblesServersIsRefusedWhileTheStoreIsOff() = runTest {
        assertFalse(RebbleStoreDownloadGate(switch(on = false), notice).mayDownload("https://binaries.rebble.io/a.pbw", timer.id, timer.title))
    }

    @Test
    fun aDownloadFromGoogleStorageGoesAheadWhileTheStoreIsOn() = runTest {
        assertTrue(RebbleStoreDownloadGate(switch(on = true), notice).mayDownload(googleLink, weatherFace.id, weatherFace.title))
        assertNull(notice.owedApp.value)
        assertEquals(emptyList(), notified)
    }

    @Test
    fun aDownloadFromAnotherHostGoesAheadWhileTheStoreIsOff() = runTest {
        val gate = RebbleStoreDownloadGate(switch(on = false), notice)
        assertTrue(gate.mayDownload("https://pebble-appstore-backend.example.r2.cloudflarestorage.com/a.pbw", timer.id, timer.title))
        assertEquals(emptyList(), notified)
    }

    @Test
    fun appsQueueNewestFirstAndEachIsNotifiedOnceEvenAfterOk() = runTest {
        notice.owe(weatherFace.id, weatherFace.title)
        notice.owe(timer.id, timer.title)
        notice.owe(weatherFace.id, weatherFace.title)
        assertEquals(timer, notice.owedApp.value)
        notice.dismiss(timer.id)
        assertEquals(weatherFace, notice.owedApp.value)
        assertEquals(0, cancelled)
        notice.owe(timer.id, timer.title)
        notice.dismiss(weatherFace.id)
        assertNull(notice.owedApp.value)
        assertEquals(1, cancelled)
        notice.owe(weatherFace.id, weatherFace.title)
        assertNull(notice.owedApp.value)
        assertEquals(listOf("Weather Face", "Timer").map(::rebbleDownloadNoticeTitle), notified.map { it.first })
    }

    @Test
    fun aMalformedStoredQueueEntryIsSkipped() {
        settings.putString("rebble_download_notice_queue", "[[\"${timer.id}\"],[\"${weatherFace.id}\",\"Weather Face\"]]")
        assertEquals(weatherFace, RebbleDownloadNotice(settings, { _, _ -> }, {}).owedApp.value)
    }

    @Test
    fun okForAnAppNotQueuedChangesNothing() = runTest {
        notice.owe(weatherFace.id, weatherFace.title)
        notice.dismiss(timer.id)
        assertEquals(weatherFace, notice.owedApp.value)
        assertEquals(0, cancelled)
        notice.owe(timer.id, timer.title)
        assertEquals(2, notified.size)
    }

    @Test
    fun theQueueAndTheNoticedAppsAreKeptInSettings() = runTest {
        notice.owe(weatherFace.id, weatherFace.title)
        notice.owe(timer.id, timer.title)
        val afterRestart = RebbleDownloadNotice(settings, { _, _ -> }, { cancelled++ })
        assertEquals(timer, afterRestart.owedApp.value)
        afterRestart.dismiss(timer.id)
        val afterAnother = RebbleDownloadNotice(settings, { title, _ -> notified += title to "" }, {})
        assertEquals(weatherFace, afterAnother.owedApp.value)
        afterAnother.owe(timer.id, timer.title)
        assertEquals(2, notified.size)
    }

    @Test
    fun theNoticeWaitsForSetupWhatsNewAndTheWeatherOffer() {
        val seen = CoreConfig(lastSeenWhatsNewVersion = WHATS_NEW_VERSION, fetchWeather = true, weatherAgreed = true)
        assertTrue(rebbleDownloadNoticeDue(onboarded = true, seen))
        assertFalse(rebbleDownloadNoticeDue(onboarded = false, seen))
        assertFalse(rebbleDownloadNoticeDue(onboarded = true, seen.copy(lastSeenWhatsNewVersion = WHATS_NEW_VERSION - 1)))
        assertFalse(rebbleDownloadNoticeDue(onboarded = true, seen.copy(weatherAgreed = false)))
    }

    @Test
    fun picturesFromRebbleOrGoogleStorageAreRefusedWhileTheStoreIsOff() = runTest {
        val off = RebbleImageGate(switch(on = false))
        val on = RebbleImageGate(switch(on = true))
        val rebblePicture = "https://assets2.rebble.io/exact/144x168/Wn2zo34FTwuUw2lAEHVl"
        assertTrue(off.refuses(rebblePicture))
        assertTrue(off.refuses(rebblePicture.toUri()))
        assertTrue(off.refuses(io.ktor.http.Url(rebblePicture)))
        assertTrue(off.refuses(googleLink))
        assertFalse(off.refuses("https://assets.repebble.com/a.png"))
        assertFalse(off.refuses(42))
        assertFalse(on.refuses(rebblePicture))
    }

    @Test
    fun aPictureRedirectedToRebbleOrGoogleIsRefusedWhileTheStoreIsOff() = runTest {
        val sent = mutableListOf<String>()
        fun client(on: Boolean) = HttpClient(
            MockEngine { request ->
                sent += request.url.host
                if (request.url.host == "pictures.example.org") {
                    respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://assets2.rebble.io/a.png"))
                } else {
                    respondOk()
                }
            },
        ) { install(refuseRebblePictureHops(switch(on))) }
        assertFailsWith<RebbleStoreOffException> { client(on = false).get("https://pictures.example.org/a.png") }
        assertEquals(listOf("pictures.example.org"), sent)
        sent.clear()
        client(on = true).get("https://pictures.example.org/a.png")
        assertEquals(listOf("pictures.example.org", "assets2.rebble.io"), sent)
    }

    private class Sources(private vararg val all: AppstoreSource) : AppstoreSourceDao {
        override suspend fun getAllEnabledSources(): List<AppstoreSource> = all.filter { it.enabled }
        override suspend fun insertSource(source: AppstoreSource): Long = error("unused")
        override fun getAllSources(): Flow<List<AppstoreSource>> = flowOf(all.toList())
        override fun getAllEnabledSourcesFlow(): Flow<List<AppstoreSource>> = error("unused")
        override suspend fun deleteSourceById(sourceId: Int) = error("unused")
        override suspend fun setSourceEnabled(sourceId: Int, isEnabled: Boolean) = error("unused")
        override suspend fun getSourceById(sourceId: Int): AppstoreSource? = error("unused")
    }
}
