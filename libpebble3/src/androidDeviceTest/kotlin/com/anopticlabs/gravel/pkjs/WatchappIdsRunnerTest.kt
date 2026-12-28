package com.anopticlabs.gravel.pkjs

import androidx.test.filters.MediumTest
import io.rebble.libpebblecommon.LibPebbleConfig
import io.rebble.libpebblecommon.LibPebbleConfigFlow
import io.rebble.libpebblecommon.WatchConfig
import io.rebble.libpebblecommon.database.dao.FakeLockerAppPermissionDao
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import io.rebble.libpebblecommon.js.JsRunner
import io.rebble.libpebblecommon.js.PKJSRunnerTests
import io.rebble.libpebblecommon.js.createJsRunner
import io.rebble.libpebblecommon.js.stopWithinTimeout
import io.rebble.libpebblecommon.locker.PermissionSetting
import io.rebble.libpebblecommon.locker.WatchappPermissionResolver
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/**
 * What watchapp code reads from `Pebble.getWatchToken`, `getAccountToken`, `getTimelineToken` and the `ready` event, on
 * both page constructions.
 */
@MediumTest
class WatchappIdsRunnerTest private constructor(private val timeline: TimelineSwitch) : PKJSRunnerTests(
    { libPebble, scope, appInfo, lockerEntry, jsPath, device, urlOpenRequests, logMessages, watchappPermissions ->
        createJsRunner(
            libPebble, scope, appInfo, lockerEntry, jsPath, device, urlOpenRequests, logMessages, watchappPermissions,
            config = LibPebbleConfig(watchConfig = WatchConfig(emulateRemoteTimeline = timeline.emulated)),
        )
    },
) {
    constructor() : this(TimelineSwitch())

    private class TimelineSwitch(var emulated: Boolean = true)

    private fun <T> withReadyRunner(
        app: Uuid,
        networkGranted: Boolean,
        js: String = "",
        permissions: WatchappPermissionResolver = permissions(networkGranted),
        block: suspend (JsRunner) -> T,
    ): T = runBlocking {
        val runner = makeRunner(js, app, watchappPermissions = permissions)
        try {
            runner.start()
            withTimeout(10.seconds) { runner.readyState.first { it } }
            block(runner)
        } finally {
            runner.stopWithinTimeout()
        }
    }

    private fun permissions(networkGranted: Boolean) = WatchappPermissionResolver(
        FakeLockerAppPermissionDao(),
        LibPebbleConfigFlow(
            MutableStateFlow(LibPebbleConfig(watchConfig = WatchConfig(watchappDefaultNetworkAllowed = networkGranted))),
        ),
    )

    private fun decoded(result: Any?) = Json.parseToJsonElement(result as String).jsonPrimitive.content

    private suspend fun timelineTokenSeenByAppCode(runner: JsRunner): String {
        runner.evalWithResult(
            "(function () { window.__timeline = 'pending'; Pebble.getTimelineToken(" +
                "function (token) { window.__timeline = 'token:' + token; }, " +
                "function () { window.__timeline = 'failed'; }); return 0; })();",
        )
        return withTimeout(10.seconds) {
            var seen = "pending"
            while (seen == "pending") {
                delay(20)
                seen = decoded(runner.evalWithResult("window.__timeline;"))
            }
            seen
        }
    }

    private fun appCodeGetsItsAppsIds(networkGranted: Boolean) {
        val app = Uuid.random()
        withReadyRunner(app, networkGranted) { runner ->
            assertEquals("watch:$app:${runner.device.watchInfo.serial}", decoded(runner.evalWithResult("Pebble.getWatchToken();")))
            assertEquals("account:$app", decoded(runner.evalWithResult("Pebble.getAccountToken();")))
            assertEquals("token:timeline:$app", timelineTokenSeenByAppCode(runner))
        }
    }

    private val storeReadyEvent =
        "Pebble.addEventListener('ready', function (e) { window.__ready = JSON.stringify(e.ready); });"

    private suspend fun readyEventSeenByAppCode(runner: JsRunner): String = withTimeout(10.seconds) {
        var seen: Any? = null
        while (seen == null || seen == "null") {
            delay(20)
            seen = runner.evalWithResult("window.__ready;")
        }
        decoded(seen)
    }

    private fun readyEventCarriesTheAppsWatchToken(networkGranted: Boolean) {
        val app = Uuid.random()
        withReadyRunner(app, networkGranted, storeReadyEvent) { runner ->
            assertEquals("[\"watch:$app:${runner.device.watchInfo.serial}\"]", readyEventSeenByAppCode(runner))
        }
    }

    // The runner's locker entry is a sideloaded app's, whose permanent ID is made from its UUID.
    private fun permanentId(app: Uuid, serial: String): String {
        val salt = "MMIxeUT[G9/U#(7V67O^EuADSw,{\$C;B}`>|-nlrQCs|t|k=P_!*LETm,RKc,BG*'"
        return MessageDigest.getInstance("MD5").digest("$serial${app.toString().uppercase()}$salt".toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    private fun aSwitchedPermanentIdArrivesWithTheNextSession(networkGranted: Boolean) {
        val app = Uuid.random()
        val permissions = permissions(networkGranted)
        withReadyRunner(app, networkGranted, storeReadyEvent, permissions) { runner ->
            val own = "watch:$app:${runner.device.watchInfo.serial}"
            assertEquals("[\"$own\"]", readyEventSeenByAppCode(runner))
            permissions.setWatchappPermission(app, LockerAppPermissionType.PermanentWatchId, PermissionSetting.Allow)
            assertEquals(own, decoded(runner.evalWithResult("Pebble.getWatchToken();")))
        }
        withReadyRunner(app, networkGranted, storeReadyEvent, permissions) { runner ->
            val permanent = permanentId(app, runner.device.watchInfo.serial)
            assertEquals("[\"$permanent\"]", readyEventSeenByAppCode(runner))
            assertEquals(permanent, decoded(runner.evalWithResult("Pebble.getWatchToken();")))
            assertEquals("account:$app", decoded(runner.evalWithResult("Pebble.getAccountToken();")))
        }
    }

    // As apps that name each saved setting after the watch token do it.
    private val readThenSaveTheme =
        "var name = Pebble.getWatchToken() + '_theme'; window.__theme = '' + localStorage.getItem(name); localStorage.setItem(name, 'dark');"

    private fun settingsSavedUnderTheWatchTokenSurviveTheSwitch(networkGranted: Boolean) {
        val app = Uuid.random()
        val permissions = permissions(networkGranted)
        val seen = listOf(PermissionSetting.FollowGlobal, PermissionSetting.Allow, PermissionSetting.FollowGlobal).map { switch ->
            runBlocking { permissions.setWatchappPermission(app, LockerAppPermissionType.PermanentWatchId, switch) }
            withReadyRunner(app, networkGranted, readThenSaveTheme, permissions) { runner ->
                decoded(runner.evalWithResult("window.__theme;")) to decoded(runner.evalWithResult("'' + localStorage.length;"))
            }
        }
        assertEquals(listOf("null" to "1", "dark" to "1", "dark" to "1"), seen)
    }

    private fun timelineTokenFailsWithoutEmulation(networkGranted: Boolean) {
        timeline.emulated = false
        withReadyRunner(Uuid.random(), networkGranted) { runner ->
            assertEquals("failed", timelineTokenSeenByAppCode(runner))
        }
    }

    @Test
    fun aGrantedAppGetsItsOwnIds() = appCodeGetsItsAppsIds(networkGranted = true)

    @Test
    fun aDeniedAppGetsItsOwnIds() = appCodeGetsItsAppsIds(networkGranted = false)

    @Test
    fun aGrantedAppsReadyEventCarriesItsWatchToken() = readyEventCarriesTheAppsWatchToken(networkGranted = true)

    @Test
    fun aDeniedAppsReadyEventCarriesItsWatchToken() = readyEventCarriesTheAppsWatchToken(networkGranted = false)

    @Test
    fun aGrantedAppsSwitchedPermanentIdArrivesWithTheNextSession() = aSwitchedPermanentIdArrivesWithTheNextSession(networkGranted = true)

    @Test
    fun aDeniedAppsSwitchedPermanentIdArrivesWithTheNextSession() = aSwitchedPermanentIdArrivesWithTheNextSession(networkGranted = false)

    @Test
    fun aGrantedAppsSettingsSavedUnderItsWatchTokenSurviveTheSwitch() = settingsSavedUnderTheWatchTokenSurviveTheSwitch(networkGranted = true)

    @Test
    fun aDeniedAppsSettingsSavedUnderItsWatchTokenSurviveTheSwitch() = settingsSavedUnderTheWatchTokenSurviveTheSwitch(networkGranted = false)

    @Test
    fun aGrantedAppGetsNoTimelineTokenWithoutEmulation() = timelineTokenFailsWithoutEmulation(networkGranted = true)

    @Test
    fun aDeniedAppGetsNoTimelineTokenWithoutEmulation() = timelineTokenFailsWithoutEmulation(networkGranted = false)
}
