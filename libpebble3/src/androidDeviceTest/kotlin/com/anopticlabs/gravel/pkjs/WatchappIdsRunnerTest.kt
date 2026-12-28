package com.anopticlabs.gravel.pkjs

import androidx.test.filters.MediumTest
import io.rebble.libpebblecommon.LibPebbleConfig
import io.rebble.libpebblecommon.WatchConfig
import io.rebble.libpebblecommon.js.JsRunner
import io.rebble.libpebblecommon.js.PKJSRunnerTests
import io.rebble.libpebblecommon.js.createJsRunner
import io.rebble.libpebblecommon.js.stopWithinTimeout
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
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
        block: suspend (JsRunner) -> T,
    ): T = runBlocking {
        val runner = makeRunner(js, app, networkGranted = networkGranted)
        try {
            runner.start()
            withTimeout(10.seconds) { runner.readyState.first { it } }
            block(runner)
        } finally {
            runner.stopWithinTimeout()
        }
    }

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

    private fun readyEventCarriesTheAppsWatchToken(networkGranted: Boolean) {
        val app = Uuid.random()
        val js = "Pebble.addEventListener('ready', function (e) { window.__ready = JSON.stringify(e.ready); });"
        withReadyRunner(app, networkGranted, js) { runner ->
            val ready = withTimeout(10.seconds) {
                var seen: Any? = null
                while (seen == null || seen == "null") {
                    delay(20)
                    seen = runner.evalWithResult("window.__ready;")
                }
                decoded(seen)
            }
            assertEquals("[\"watch:$app:${runner.device.watchInfo.serial}\"]", ready)
        }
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
    fun aGrantedAppGetsNoTimelineTokenWithoutEmulation() = timelineTokenFailsWithoutEmulation(networkGranted = true)

    @Test
    fun aDeniedAppGetsNoTimelineTokenWithoutEmulation() = timelineTokenFailsWithoutEmulation(networkGranted = false)
}
