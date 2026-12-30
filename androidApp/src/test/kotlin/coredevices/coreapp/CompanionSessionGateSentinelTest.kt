package coredevices.coreapp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Source sentinel for Gravel's call sites in the upstream-owned
 * `CompanionAppLifecycleManager`, which no unit test can construct (Room and WebView
 * dependencies): the session gate that keeps an app being reset out, the lookup of a starting
 * session's locker entry under the store lock, in
 * `handleNewRunningApp` the comparison of the file's app with the locker
 * entry, the one-shot read of the Network grant and the PebbleKit toggle, Network grant and
 * denied-session switch watcher launches, and in
 * `createCompanionApps` the `shouldRunPkjs` gate and the PebbleKit toggle session gate. A sync
 * merge that resolves any of these to upstream's text removes the call, which the called
 * functions' own tests cannot notice.
 *
 * The checks match text with line comments removed. Each watcher's arguments are matched inside
 * that watcher's own call or block. Not checked: the session generation the watchers are given,
 * text inside a block comment, which would satisfy a check, and which function the matched text
 * sits in: every check but the watchers' arguments is satisfied by a match anywhere in the file,
 * the file's app comparison by one right after a `val pbw = PbwApp(...)` in any function.
 * [knownBadEditsAreNoticed] applies known-bad edits to the real source; not every check has one.
 */
class CompanionSessionGateSentinelTest {

    private val manager =
        "libpebble3/src/commonMain/kotlin/io/rebble/libpebblecommon/connection/endpointmanager/CompanionAppLifecycleManager.kt"

    private val source by lazy { TrackedTree.file(manager).readText() }

    private val networkPermission = """lockerEntry\s*\.\s*id\s*,\s*LockerAppPermissionType\s*\.\s*Network\s*\)"""
    private val restartCallback = Regex("""requestRestart\s*=\s*sessionCoordinator\s*::\s*requestRestart""")
    private val ownApp = Regex("""app\s*=\s*lockerEntry\s*\.\s*id\s*,""")
    private val pbwLoad = Regex("""val\s+pbw\s*=\s*PbwApp\(""")
    private val fileAppGuard = Regex("""^\s*if\s*\(\s*!\s*pbw\s*\.\s*namesApp\(\s*lockerEntry\s*\.\s*id\s*\)\s*\)\s*\{""")

    private fun code(text: String) = text.lines().joinToString("\n") { it.substringBefore("//") }

    /** The text from the end of [head]'s first match to the bracket that closes it; [head] ends on the opening one. */
    private fun enclosedBy(text: String, head: Regex): String? {
        val start = (head.find(text) ?: return null).range.last
        val (open, close) = if (text[start] == '(') '(' to ')' else '{' to '}'
        var depth = 0
        for (i in start until text.length) {
            if (text[i] == open) depth++
            if (text[i] == close && --depth == 0) return text.substring(start + 1, i)
        }
        return null
    }

    /** The text after the bracket that closes [head]'s first match; [head] ends on the opening one. */
    private fun following(text: String, head: Regex): String? {
        val inside = enclosedBy(text, head) ?: return null
        return text.substring(head.find(text)!!.range.last + inside.length + 2)
    }

    /** The message of every check that [text] fails. */
    private fun problems(text: String): List<String> = buildList {
        val code = code(text)
        fun check(holds: Boolean, message: String) {
            if (!holds) add(message)
        }

        check(
            Regex("""latestRunningApp\s*=\s*\{\s*sessionGate\s*\.\s*allowedNow\(\s*appRunStateService\s*\.\s*runningApp\s*\.\s*value\s*,\s*watch\s*\)\s*\}""")
                .containsMatchIn(code) &&
                Regex("""sessionCoordinator\s*\.\s*run\(\s*sessionGate\s*\.\s*allowed\(\s*appRunStateService\s*\.\s*runningApp\s*,\s*watch\s*\)\s*\)""")
                    .containsMatchIn(code),
            "sessions follow the running app past the session gate",
        )
        check(
            Regex("""mayStart\s*=\s*\{\s*sessionGate\s*\.\s*tryEnter\(\s*this\s*,\s*it\s*,\s*watch\s*\)\s*\}""").containsMatchIn(code),
            "a session no longer registers with the session gate before it starts",
        )
        check(
            Regex("""stopSession\s*=\s*\{\s*try\s*\{\s*handleAppStop\(\)\s*\}\s*finally\s*\{\s*sessionGate\s*\.\s*leave\(\s*this\s*\)\s*\}\s*\}""")
                .containsMatchIn(code),
            "a session no longer leaves the session gate once it has stopped",
        )
        check(
            Regex("""startSession\s*=\s*\{\s*uuid\s*->\s*val\s+lockerEntry\s*=\s*lockerStoreLock\s*\.\s*withLock\s*\{\s*lockerEntryDao\s*\.\s*getEntry\(\s*uuid\s*\)\s*\}""")
                .containsMatchIn(code),
            "startSession no longer waits for a store listing that is being added before it reads the locker entry",
        )

        // The comparison is the statement after the file's load, and its block is a log line, the stop and the return.
        val refusal = enclosedBy(following(code, pbwLoad).orEmpty(), fileAppGuard).orEmpty().trim()
        check(
            Regex("""^(?:logger\s*\.\s*w\s*\{[^\n]*\}\s*)?handleAppStop\(\)\s*return$""").matches(refusal),
            "handleNewRunningApp no longer ends a session whose file names another app than its locker entry",
        )

        check(
            Regex("""val\s+networkGranted\s*=\s*watchappPermissions\s*\.\s*isWatchappPermissionGranted\(\s*$networkPermission""")
                .containsMatchIn(code),
            "handleNewRunningApp no longer reads the app's Network grant once for the session",
        )
        check(
            Regex("""createCompanionApps\(\s*pbw\s*,\s*lockerEntry\s*,\s*watchConfig\s*,\s*networkGranted\s*,?\s*\)""").containsMatchIn(code),
            "createCompanionApps no longer builds the session from the config snapshot and the grant read",
        )

        val toggleWatcher = enclosedBy(code, Regex("""activeAppScope\s*\.\s*launchPlatformSessionGateWatcher\(""")).orEmpty()
        check(toggleWatcher.isNotEmpty(), "handleNewRunningApp no longer launches the PebbleKit toggle watcher on the session scope")
        check(
            Regex("""builtWith\s*=\s*watchConfig\s*\.\s*allowsPlatformCompanionSession\(""").containsMatchIn(toggleWatcher),
            "the toggle watcher's baseline no longer comes from the config snapshot the session was built from",
        )
        check(ownApp.containsMatchIn(toggleWatcher), "the toggle watcher no longer names the session's own app")
        check(restartCallback.containsMatchIn(toggleWatcher), "the toggle watcher no longer asks the session coordinator for the restart")

        val grantWatcherBlock = enclosedBy(code, Regex("""if\s*\(\s*pbw\s*\.\s*hasPKJS\s*\)\s*\{""")).orEmpty()
        val grantWatcher = enclosedBy(grantWatcherBlock, Regex("""activeAppScope\s*\.\s*launchNetworkGrantWatcher\(""")).orEmpty()
        check(
            grantWatcher.isNotEmpty(),
            "handleNewRunningApp no longer launches the Network grant watcher on the session scope " +
                "for an app with a PebbleKit JS side",
        )
        check(
            Regex("""watchappPermissionGranted\(\s*$networkPermission""").containsMatchIn(grantWatcherBlock),
            "the grant watcher no longer watches the app's Network grant",
        )
        check(
            Regex("""builtWith\s*=\s*networkGranted\s*,""").containsMatchIn(grantWatcher),
            "the grant watcher's baseline is no longer the grant the session was built with",
        )
        check(ownApp.containsMatchIn(grantWatcher), "the grant watcher no longer names the session's own app")
        check(restartCallback.containsMatchIn(grantWatcher), "the grant watcher no longer asks the session coordinator for the restart")
        check(!code.contains("denyToAllowTransitions"), "upstream sync brought back the one-direction restart")

        check(
            Regex("""val\s+pkjsRunning\s*=\s*newApps\s*\.\s*any\s*\{\s*it\s+is\s+PKJSApp\s*\}""").containsMatchIn(code),
            "pkjsRunning no longer says whether the session got its PebbleKit JS side",
        )
        val switchWatcherBlock = enclosedBy(
            code,
            Regex("""if\s*\(\s*pbw\s*\.\s*hasPKJS\s*&&\s*!\s*networkGranted\s*\)\s*\{"""),
        ).orEmpty()
        val switchWatcher = enclosedBy(switchWatcherBlock, Regex("""activeAppScope\s*\.\s*launchDeniedPkjsSwitchWatcher\(""")).orEmpty()
        check(
            switchWatcher.isNotEmpty() &&
                Regex("""^activeAppScope\s*\.\s*launchDeniedPkjsSwitchWatcher\(""").containsMatchIn(switchWatcherBlock.trim()),
            "handleNewRunningApp no longer launches the denied-session switch watcher on the session scope " +
                "for every Network-denied app with a PebbleKit JS side",
        )
        check(
            Regex("""config\s*=\s*libPebbleConfigFlow\s*\.\s*flow\s*,""").containsMatchIn(switchWatcher),
            "the switch watcher no longer watches the live config",
        )
        check(
            Regex("""enforcement\s*=\s*networkDenyEnforcement\s*,""").containsMatchIn(switchWatcher),
            "the switch watcher no longer decides with the enforcement the session was built under",
        )
        check(
            Regex("""builtWith\s*=\s*pkjsRunning\s*,""").containsMatchIn(switchWatcher),
            "the switch watcher's baseline is no longer whether the session got its PebbleKit JS side",
        )
        check(ownApp.containsMatchIn(switchWatcher), "the switch watcher no longer names the session's own app")
        check(restartCallback.containsMatchIn(switchWatcher), "the switch watcher no longer asks the session coordinator for the restart")

        check(
            Regex(
                """val\s+runPkjs\s*=\s*shouldRunPkjs\(\s*pbw\s*\.\s*hasPKJS\s*,\s*networkGranted\s*,\s*networkDenyEnforcement\s*,\s*watchConfig\s*\.\s*deniedPkjsWithoutPrimaryLayer\s*,?\s*\)""",
            ).containsMatchIn(code),
            "createCompanionApps no longer consults shouldRunPkjs with the switch from its config snapshot",
        )
        check(
            Regex("""val\s+pkjsApp\s*=\s*if\s*\(\s*runPkjs\s*\)""").containsMatchIn(code),
            "the PebbleKit JS session is no longer created under shouldRunPkjs's answer",
        )
        check(
            Regex("""pkjsApp\s*\?\.\s*let\s*\{\s*add\(\s*it\s*\)\s*\}""").containsMatchIn(code),
            "createCompanionApps no longer returns the PebbleKit JS session it created",
        )
        // On the snapshot parameter itself: `x.watchConfig.allowsPlatformCompanionSession(` does not match.
        check(
            Regex(
                """(?<![\w.])watchConfig\s*\.\s*allowsPlatformCompanionSession\(\s*pbw\s*\.\s*info\s*,\s*pkjsRunning\s*=\s*pkjsApp\s*!=\s*null\s*,?\s*\)""",
            ).containsMatchIn(code),
            "createCompanionApps no longer consults watchConfig.allowsPlatformCompanionSession " +
                "before creating the platform session",
        )
        check(
            !code.contains("appMessageToMultipleCompanions || pkjsApp == null"),
            "upstream's ungated session condition is back in createCompanionApps",
        )
    }

    @Test
    fun theManagerHoldsEveryGravelCallSite() {
        assertEquals(emptyList(), problems(source))
    }

    private fun String.edited(old: String, new: String): String {
        assertTrue(contains(old), "the manager no longer holds the text this edit replaces: $old")
        return replaceFirst(old, new)
    }

    private val fileAppRefusal = """            if (!pbw.namesApp(lockerEntry.id)) {
                logger.w { "Not starting companion apps for ${'$'}{lockerEntry.id}: its pbw's appinfo names another app" }
                handleAppStop()
                return
            }
"""
    private val grantWatcherBaseline = "builtWith = networkGranted,"
    private val toggleWatcherBaseline = "builtWith = watchConfig.allowsPlatformCompanionSession(pbw.info, pkjsRunning),"

    @Test
    fun knownBadEditsAreNoticed() {
        val edits: Map<String, Pair<String, (String) -> String>> = mapOf(
            "sessions follow the running app itself" to ("past the session gate" to {
                it.edited("sessionGate.allowed(appRunStateService.runningApp, watch)", "appRunStateService.runningApp")
            }),
            "a session leaves the gate before it has stopped" to ("once it has stopped" to {
                it.edited("                handleAppStop()\n            } finally {\n                sessionGate.leave(this)\n", "                sessionGate.leave(this)\n            } finally {\n                handleAppStop()\n")
            }),
            "a session starts without registering" to ("before it starts" to {
                it.edited("mayStart = { sessionGate.tryEnter(this, it, watch) },", "")
            }),
            "the locker entry is read without the lock" to ("before it reads the locker entry" to {
                it.edited("lockerStoreLock.withLock { lockerEntryDao.getEntry(uuid) }", "lockerEntryDao.getEntry(uuid)")
            }),
            "the file's app is not compared" to ("names another app than its locker entry" to {
                it.edited("if (!pbw.namesApp(lockerEntry.id)) {", "if (false) {")
            }),
            "the file's app is compared with itself" to ("names another app than its locker entry" to {
                it.edited("pbw.namesApp(lockerEntry.id)", "pbw.namesApp(Uuid.parse(pbw.info.uuid))")
            }),
            "a file that names another app is logged and its session built" to ("names another app than its locker entry" to {
                it.edited("                handleAppStop()\n                return\n            }\n            if (runningApps", "            }\n            if (runningApps")
            }),
            "the file's app is compared only for apps with phone-side code" to ("names another app than its locker entry" to {
                it.edited("            if (!pbw.namesApp(lockerEntry.id)) {", "            if (pbw.hasPKJS) if (!pbw.namesApp(lockerEntry.id)) {")
            }),
            "a refused session is stopped only for apps with phone-side code" to ("names another app than its locker entry" to {
                it.edited("                handleAppStop()\n                return\n            }\n            if (runningApps", "                if (pbw.hasPKJS) handleAppStop()\n                return\n            }\n            if (runningApps")
            }),
            "a refused session is stopped under a condition on the line above" to ("names another app than its locker entry" to {
                it.edited("                handleAppStop()\n                return\n            }\n            if (runningApps", "                if (pbw.hasPKJS)\n                    handleAppStop()\n                return\n            }\n            if (runningApps")
            }),
            "a file that names another app returns early only without phone-side code" to ("names another app than its locker entry" to {
                it.edited("                handleAppStop()\n                return\n            }\n            if (runningApps", "                if (!pbw.hasPKJS) return\n                handleAppStop()\n                return\n            }\n            if (runningApps")
            }),
            "the file's app is compared once the companion apps exist" to ("names another app than its locker entry" to {
                val built = "            runningApps.value = newApps\n"
                it.edited(fileAppRefusal, "").edited(built, built + fileAppRefusal)
            }),
            "the one-shot read takes the Location grant" to ("reads the app's Network grant once" to {
                it.edited(".isWatchappPermissionGranted(lockerEntry.id, LockerAppPermissionType.Network)", ".isWatchappPermissionGranted(lockerEntry.id, LockerAppPermissionType.Location)")
            }),
            "the grant watcher watches the Location grant" to ("no longer watches the app's Network grant" to {
                it.edited(".watchappPermissionGranted(lockerEntry.id, LockerAppPermissionType.Network)", ".watchappPermissionGranted(lockerEntry.id, LockerAppPermissionType.Location)")
            }),
            "the grant watcher names another app" to ("the grant watcher no longer names the session's own app" to {
                val call = "activeAppScope.launchNetworkGrantWatcher("
                it.substringBefore(call) + call + it.substringAfter(call).edited("app = lockerEntry.id,", "app = Uuid.NIL,")
            }),
            "the two watchers' baselines are swapped" to ("baseline" to {
                it.edited(toggleWatcherBaseline, "builtWith = SWAP,")
                    .edited(grantWatcherBaseline, toggleWatcherBaseline)
                    .edited("builtWith = SWAP,", grantWatcherBaseline)
            }),
            "the PebbleKit JS session is created and not returned" to ("no longer returns the PebbleKit JS session" to {
                it.edited("pkjsApp?.let { add(it) }", "// pkjsApp?.let { add(it) }")
            }),
            "the toggle watcher loses its restart callback" to ("the toggle watcher no longer asks the session coordinator" to {
                it.edited("requestRestart = sessionCoordinator::requestRestart,", "requestRestart = { _, _ -> },")
            }),
            "the grant watcher launches for every app" to ("Network grant watcher on the session scope" to {
                it.edited("if (pbw.hasPKJS) {", "run {")
            }),
            "the switch watcher launches only for granted sessions" to ("denied-session switch watcher on the session scope" to {
                it.edited("if (pbw.hasPKJS && !networkGranted) {", "if (pbw.hasPKJS && networkGranted) {")
            }),
            "the switch watcher launches only where the switch applies at the build" to ("denied-session switch watcher on the session scope" to {
                it.edited(
                    "if (pbw.hasPKJS && !networkGranted) {",
                    "if (pbw.hasPKJS && !networkGranted && networkDenyEnforcement.deniedPkjsSwitchApplies) {",
                )
            }),
            "the switch watcher launches under a nested applicability guard" to ("denied-session switch watcher on the session scope" to {
                it.edited(
                    "if (pbw.hasPKJS && !networkGranted) {\n                activeAppScope.launchDeniedPkjsSwitchWatcher(",
                    "if (pbw.hasPKJS && !networkGranted) {\n                if (networkDenyEnforcement.deniedPkjsSwitchApplies) activeAppScope.launchDeniedPkjsSwitchWatcher(",
                )
            }),
            "the switch watcher starts from the opposite value" to ("whether the session got its PebbleKit JS side" to {
                it.edited("builtWith = pkjsRunning,", "builtWith = !pkjsRunning,")
            }),
            "the switch watcher starts from the switch snapshot" to ("whether the session got its PebbleKit JS side" to {
                it.edited("builtWith = pkjsRunning,", "builtWith = watchConfig.deniedPkjsWithoutPrimaryLayer,")
            }),
            "the switch watcher decides with a fail-closed stand-in" to ("enforcement the session was built under" to {
                it.edited("enforcement = networkDenyEnforcement,", "enforcement = UnreportedNetworkDenyEnforcement,")
            }),
            "the gate ignores the switch" to ("consults shouldRunPkjs with the switch" to {
                it.edited("networkDenyEnforcement, watchConfig.deniedPkjsWithoutPrimaryLayer)", "networkDenyEnforcement, true)")
            }),
        )
        for ((name, case) in edits) {
            val (expected, edit) = case
            val edited = edit(source)
            assertNotEquals(source, edited, name)
            assertTrue(problems(edited).any { expected in it }, "went unnoticed: $name, ${problems(edited)}")
        }
    }

    @Test
    fun harmlessRefactorsStayGreen() {
        val grantFlow = "grant = watchappPermissions\n                        .watchappPermissionGranted(lockerEntry.id, LockerAppPermissionType.Network),"
        val refactors: Map<String, (String) -> String> = mapOf(
            "the grant flow is hoisted into a local inside the block" to {
                it.edited(
                    "                activeAppScope.launchNetworkGrantWatcher(\n                    $grantFlow",
                    "                val grantFlow = watchappPermissions\n" +
                        "                    .watchappPermissionGranted(lockerEntry.id, LockerAppPermissionType.Network)\n" +
                        "                activeAppScope.launchNetworkGrantWatcher(\n                    grant = grantFlow,",
                )
            },
            "the file's load is broken over lines" to {
                it.edited(
                    "PbwApp(lockerPBWCache.getPBWFileForApp(lockerEntry.id, lockerEntry.version, locker))",
                    "PbwApp(\n                lockerPBWCache.getPBWFileForApp(\n                    lockerEntry.id, lockerEntry.version, locker,\n                ),\n            )",
                )
            },
            "a file that names another app is refused without a log line" to {
                it.edited("                logger.w { \"Not starting companion apps for", "                // logger.w { \"Not starting companion apps for")
            },
            "another watcher reuses the restart callback" to {
                it.edited(
                    "            if (pbw.hasPKJS) {",
                    "            activeAppScope.launchAnotherWatcher(requestRestart = sessionCoordinator::requestRestart)\n            if (pbw.hasPKJS) {",
                )
            },
        )
        for ((name, refactor) in refactors) {
            val edited = refactor(source)
            assertNotEquals(source, edited, name)
            assertEquals(emptyList(), problems(edited), name)
        }
    }
}
