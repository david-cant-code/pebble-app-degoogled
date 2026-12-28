package com.anopticlabs.gravel.install

import DocumentAttachment
import io.rebble.libpebblecommon.SystemAppIDs
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.Location
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.Network
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType.PermanentWatchId
import io.rebble.libpebblecommon.locker.PermissionSetting
import io.rebble.libpebblecommon.locker.PermissionSetting.Allow
import io.rebble.libpebblecommon.locker.PermissionSetting.Deny
import io.rebble.libpebblecommon.locker.PermissionSetting.FollowGlobal
import io.rebble.libpebblecommon.metadata.pbw.appinfo.AndroidCompanionAppInstance
import io.rebble.libpebblecommon.metadata.pbw.appinfo.AndroidCompanionAppRoot
import io.rebble.libpebblecommon.metadata.pbw.appinfo.CompanionApp
import io.rebble.libpebblecommon.metadata.pbw.appinfo.PbwAppInfo
import io.rebble.libpebblecommon.metadata.pbw.appinfo.Resources
import io.rebble.libpebblecommon.metadata.pbw.appinfo.Watchapp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.RawSource
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import com.anopticlabs.gravel.locker.PbwRefusal
import kotlin.uuid.Uuid

class SideloadInstallerTest {
    private val directory = Path(SystemTemporaryDirectory, "sideload-installer-test-${Uuid.random()}")
    private val appId = Uuid.random()

    @AfterTest
    fun removeDirectory() {
        if (SystemFileSystem.exists(directory)) {
            SystemFileSystem.list(directory).forEach { SystemFileSystem.delete(it) }
            SystemFileSystem.delete(directory)
        }
    }

    private fun copied(): IncomingCopy.Copied {
        SystemFileSystem.createDirectories(directory)
        val file = Path(directory, "${Uuid.random()}.pbw")
        SystemFileSystem.sink(file).close()
        return IncomingCopy.Copied(file)
    }

    private class FakeTarget : SideloadTarget {
        val installed = mutableMapOf<Uuid, InstalledApp>()
        val settings = mutableMapOf<Pair<Uuid, LockerAppPermissionType>, PermissionSetting>()
        var classic = false
        var watch: LanguageWatch? = LanguageWatch("watch-1", "Time 2")
        var watchConnectedAtInstall = true
        var failLookup = false
        // Held under NonCancellable, as a blocked database read would be.
        var lookupGate: CompletableDeferred<Unit>? = null
        val sideloads = mutableListOf<Pair<Path, Map<LockerAppPermissionType, PermissionSetting>>>()
        val fileExistedAtSideload = mutableListOf<Boolean>()
        val languageInstalls = mutableListOf<Triple<String, Path, String>>()

        override suspend fun installedApp(id: Uuid): InstalledApp? {
            lookupGate?.let { withContext(NonCancellable) { it.await() } }
            if (failLookup) error("database gone")
            return installed[id]
        }
        override suspend fun permissionSetting(id: Uuid, type: LockerAppPermissionType) = settings[id to type] ?: FollowGlobal
        override fun classicPebbleKitOn() = classic
        override suspend fun sideload(file: Path, permissions: Map<LockerAppPermissionType, PermissionSetting>): Boolean {
            fileExistedAtSideload += SystemFileSystem.exists(file)
            sideloads += file to permissions
            return true
        }
        override fun languageWatch() = watch
        override fun installLanguagePack(watchId: String, file: Path, name: String): Boolean {
            if (!watchConnectedAtInstall) return false
            languageInstalls += Triple(watchId, file, name)
            return true
        }
    }

    private fun info(
        uuid: String = appId.toString(),
        companions: List<String?> = emptyList(),
        watchface: Boolean = false,
        companyName: String = "Dev",
    ) = PbwAppInfo(
        uuid = uuid,
        shortName = "Clk",
        longName = "Clock",
        companyName = companyName,
        versionLabel = "1.2",
        resources = Resources(),
        watchapp = Watchapp(watchface = watchface),
        companionApp = if (companions.isEmpty()) null else CompanionApp(
            AndroidCompanionAppRoot(apps = companions.map { AndroidCompanionAppInstance(it) }),
        ),
    )

    private fun TestScope.installer(
        target: FakeTarget,
        refusal: PbwRefusal? = null,
        readApp: (Path) -> PbwAppInfo = { info() },
    ) = SideloadInstaller(target, this, readApp, StandardTestDispatcher(testScheduler), { refusal })

    // The confirm button of the step on screen.
    private fun SideloadInstaller.advance() = next((pending.value as PendingApp).step)

    private fun TestScope.messages(installer: SideloadInstaller): List<String> {
        val seen = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { installer.messages.collect { seen += it } }
        return seen
    }

    @Test
    fun aNewAppGoesThroughItsStepsAndInstallsWithTheChosenPermissions() = runTest {
        val target = FakeTarget()
        val installer = installer(target)
        val copy = copied()
        assertTrue(installer.offerApp { copy })
        advanceUntilIdle()
        val confirm = assertIs<PendingApp>(installer.pending.value)
        assertEquals(AppInstallStep.Confirm, confirm.step)
        assertEquals("Clock", confirm.title)
        assertEquals("Dev", confirm.developer)
        assertEquals("1.2", confirm.version)
        assertNull(confirm.replaces)
        assertEquals(FollowGlobal, confirm.network)
        assertEquals(FollowGlobal, confirm.location)
        assertFalse(confirm.hasCompanionStep)

        installer.advance()
        assertEquals(AppInstallStep.Permissions, (installer.pending.value as PendingApp).step)
        installer.setPermission(Network, Allow)
        installer.advance()
        advanceUntilIdle()

        assertNull(installer.pending.value)
        val chosen = mapOf(Network to Allow, Location to FollowGlobal, PermanentWatchId to FollowGlobal)
        assertEquals(listOf(copy.file to chosen), target.sideloads)
        assertEquals(listOf(true), target.fileExistedAtSideload)
        assertFalse(SystemFileSystem.exists(copy.file))
    }

    @Test
    fun aReplacementNamesTheInstalledAppAndStartsAtItsSettings() = runTest {
        val target = FakeTarget().apply {
            installed[appId] = InstalledApp("Old Clock", "1.0")
            settings[appId to Network] = Deny
            settings[appId to Location] = Allow
        }
        val installer = installer(target)
        installer.offerApp { copied() }
        advanceUntilIdle()
        val app = assertIs<PendingApp>(installer.pending.value)
        assertEquals(InstalledApp("Old Clock", "1.0"), app.replaces)
        assertEquals(Deny, app.network)
        assertEquals(Allow, app.location)
        installer.advance()
        installer.advance()
        advanceUntilIdle()
        val kept = mapOf(Network to Deny, Location to Allow, PermanentWatchId to FollowGlobal)
        assertEquals(kept, target.sideloads.single().second)
    }

    // The step's app after offering a replacement of an app whose permanent watch ID is [stored], and the installer.
    private fun TestScope.replacing(target: FakeTarget, stored: PermissionSetting): SideloadInstaller {
        target.installed[appId] = InstalledApp("Old Clock", "1.0")
        target.settings[appId to PermanentWatchId] = stored
        return installer(target).also {
            it.offerApp { copied() }
            advanceUntilIdle()
            it.advance()
        }
    }

    private fun SideloadInstaller.permanentWatchId() = (pending.value as PendingApp).permanentWatchId

    @Test
    fun aReplacementKeepsThePermanentWatchIdItsStepShows() = runTest {
        val target = FakeTarget()
        val installer = replacing(target, Allow)
        assertEquals(Allow, installer.permanentWatchId())
        installer.advance()
        advanceUntilIdle()
        assertEquals(mapOf(Network to FollowGlobal, Location to FollowGlobal, PermanentWatchId to Allow), target.sideloads.single().second)
    }

    @Test
    fun aReplacementsPermanentWatchIdCanBeTurnedOff() = runTest {
        val target = FakeTarget()
        val installer = replacing(target, Allow)
        installer.setPermission(PermanentWatchId, FollowGlobal)
        assertEquals(FollowGlobal, installer.permanentWatchId())
        installer.advance()
        advanceUntilIdle()
        assertEquals(FollowGlobal, target.sideloads.single().second[PermanentWatchId])
    }

    @Test
    fun theStepsDoNotOfferAPermanentWatchIdTheReplacedAppHasOff() = runTest {
        for (stored in listOf(FollowGlobal, Deny)) {
            val target = FakeTarget()
            val installer = replacing(target, stored)
            installer.setPermission(PermanentWatchId, Allow)
            assertNull(installer.permanentWatchId())
            installer.advance()
            advanceUntilIdle()
            assertEquals(FollowGlobal, target.sideloads.single().second[PermanentWatchId], "$stored")
        }
    }

    @Test
    fun permissionChoicesCountOnlyAtTheirStep() = runTest {
        val installer = installer(FakeTarget())
        installer.offerApp { copied() }
        advanceUntilIdle()
        installer.setPermission(Location, Allow)
        assertEquals(FollowGlobal, (installer.pending.value as PendingApp).location)
    }

    @Test
    fun anAppThatNamesCompanionsShowsThemAsAThirdStep() = runTest {
        val target = FakeTarget()
        val installer = installer(target, readApp = { info(companions = listOf("com.example.one", "com.example.one", "com.example.two")) })
        installer.offerApp { copied() }
        advanceUntilIdle()
        val app = assertIs<PendingApp>(installer.pending.value)
        assertTrue(app.usesPebbleKit2)
        assertEquals(listOf("com.example.one", "com.example.two"), app.companions)
        installer.advance()
        installer.advance()
        assertEquals(AppInstallStep.Companions, (installer.pending.value as PendingApp).step)
        assertEquals(emptyList(), target.sideloads)
        installer.advance()
        advanceUntilIdle()
        assertEquals(1, target.sideloads.size)
    }

    @Test
    fun classicPebbleKitOnShowsTheThirdStepForAnAppWithoutCompanions() = runTest {
        val installer = installer(FakeTarget().apply { classic = true })
        installer.offerApp { copied() }
        advanceUntilIdle()
        val app = assertIs<PendingApp>(installer.pending.value)
        assertFalse(app.usesPebbleKit2)
        assertTrue(app.classicPebbleKitOn)
        installer.advance()
        installer.advance()
        assertEquals(AppInstallStep.Companions, (installer.pending.value as PendingApp).step)
    }

    @Test
    fun aBlankCompanionEntryStillCountsAsPebbleKit2() = runTest {
        val installer = installer(FakeTarget(), readApp = { info(companions = listOf(" ")) })
        installer.offerApp { copied() }
        advanceUntilIdle()
        val app = assertIs<PendingApp>(installer.pending.value)
        assertTrue(app.hasCompanionStep)
        assertEquals(listOf("(no name)"), app.companions)
    }

    @Test
    fun cancelAtAnyStepDeletesTheFileAndInstallsNothing() = runTest {
        val target = FakeTarget()
        val installer = installer(target, readApp = { info(companions = listOf("com.example.one")) })
        AppInstallStep.entries.forEach { step ->
            val copy = copied()
            assertTrue(installer.offerApp { copy })
            advanceUntilIdle()
            while ((installer.pending.value as PendingApp).step != step) installer.advance()
            installer.cancel()
            advanceUntilIdle()
            assertNull(installer.pending.value)
            assertFalse(SystemFileSystem.exists(copy.file), "file left at $step")
        }
        assertEquals(emptyList(), target.sideloads)
    }

    @Test
    fun aSecondFileIsTurnedAwayWhileTheFirstsStepsAreOpen() = runTest {
        val installer = installer(FakeTarget())
        val messages = messages(installer)
        installer.offerApp { copied() }
        advanceUntilIdle()
        val first = installer.pending.value
        assertFalse(installer.offerApp { error("the second file must not be copied") })
        assertFalse(installer.offerLanguagePack("fr.pbl") { error("the second file must not be copied") })
        advanceUntilIdle()
        assertEquals(first, installer.pending.value)
        assertEquals(listOf(FINISH_CURRENT_INSTALL_MESSAGE, FINISH_CURRENT_INSTALL_MESSAGE), messages)
    }

    @Test
    fun aSecondFileIsTurnedAwayWhileTheFirstIsBeingCopied() = runTest {
        val installer = installer(FakeTarget())
        val copying = CompletableDeferred<IncomingCopy>()
        installer.offerApp { copying.await() }
        runCurrent()
        assertFalse(installer.offerApp { error("the second file must not be copied") })
        copying.complete(copied())
        advanceUntilIdle()
        assertIs<PendingApp>(installer.pending.value)
    }

    @Test
    fun aFileClaimingABuiltInIsRefused() = runTest {
        val installer = installer(FakeTarget(), readApp = { info(uuid = SystemAppIDs.SETTINGS_APP_UUID.toString()) })
        val messages = messages(installer)
        val copy = copied()
        installer.offerApp { copy }
        advanceUntilIdle()
        assertNull(installer.pending.value)
        assertFalse(SystemFileSystem.exists(copy.file))
        assertEquals(listOf(BUILT_IN_APP_MESSAGE), messages)
        assertTrue(installer.offerApp { copied() }, "the steps stayed taken")
    }

    @Test
    fun aFileThatIsNotAnAppIsRefused() = runTest {
        listOf<(Path) -> PbwAppInfo>({ error("not a zip") }, { info(uuid = "not-a-uuid") }).forEach { readApp ->
            val installer = installer(FakeTarget(), readApp = readApp)
            val messages = messages(installer)
            val copy = copied()
            installer.offerApp { copy }
            advanceUntilIdle()
            assertNull(installer.pending.value)
            assertFalse(SystemFileSystem.exists(copy.file))
            assertEquals(listOf(NOT_AN_APP_MESSAGE), messages)
        }
    }

    @Test
    fun aFailedLookupDeletesTheFileAndFreesTheSteps() = runTest {
        val target = FakeTarget().apply { failLookup = true }
        val installer = installer(target)
        val messages = messages(installer)
        val copy = copied()
        installer.offerApp { copy }
        advanceUntilIdle()
        assertNull(installer.pending.value)
        assertFalse(SystemFileSystem.exists(copy.file))
        assertEquals(listOf(COULD_NOT_OPEN_FILE_MESSAGE), messages)
        target.failLookup = false
        assertTrue(installer.offerApp { copied() })
    }

    @Test
    fun aCopyThatFailedShowsWhyAndFreesTheSteps() = runTest {
        val installer = installer(FakeTarget())
        val messages = messages(installer)
        installer.offerApp { IncomingCopy.TooLarge }
        advanceUntilIdle()
        installer.offerLanguagePack("fr.pbl") { IncomingCopy.Unreadable }
        advanceUntilIdle()
        assertNull(installer.pending.value)
        assertEquals(listOf(FILE_TOO_LARGE_MESSAGE, COULD_NOT_OPEN_FILE_MESSAGE), messages)
    }

    @Test
    fun aLanguagePackIsConfirmedThenInstalledOnTheWatchItNamed() = runTest {
        val target = FakeTarget()
        val installer = installer(target)
        val messages = messages(installer)
        val copy = copied()
        installer.offerLanguagePack("fr.pbl") { copy }
        advanceUntilIdle()
        val pack = assertIs<PendingLanguagePack>(installer.pending.value)
        assertEquals(LanguageWatch("watch-1", "Time 2"), pack.watch)
        assertEquals(emptyList(), target.languageInstalls)
        installer.installLanguagePack()
        assertEquals(listOf(Triple("watch-1", copy.file, pack.shownName)), target.languageInstalls)
        assertEquals(listOf(INSTALLING_LANGUAGE_PACK_MESSAGE), messages)
        assertNull(installer.pending.value)
    }

    @Test
    fun aLanguagePackWithNoWatchIsRefused() = runTest {
        val installer = installer(FakeTarget().apply { watch = null })
        val messages = messages(installer)
        val copy = copied()
        installer.offerLanguagePack("fr.pbl") { copy }
        advanceUntilIdle()
        assertNull(installer.pending.value)
        assertFalse(SystemFileSystem.exists(copy.file))
        assertEquals(listOf(NO_LANGUAGE_WATCH_MESSAGE), messages)
    }

    @Test
    fun aLanguagePackWhoseWatchLeftIsNotInstalled() = runTest {
        val target = FakeTarget()
        val installer = installer(target)
        val messages = messages(installer)
        val copy = copied()
        installer.offerLanguagePack("fr.pbl") { copy }
        advanceUntilIdle()
        target.watchConnectedAtInstall = false
        installer.installLanguagePack()
        assertFalse(SystemFileSystem.exists(copy.file))
        assertEquals(listOf(NO_LANGUAGE_WATCH_MESSAGE), messages)
    }

    @Test
    fun aTapForAStepThatHasMovedOnIsIgnored() = runTest {
        val target = FakeTarget()
        val installer = installer(target)
        installer.offerApp { copied() }
        advanceUntilIdle()
        installer.next(AppInstallStep.Confirm)
        installer.next(AppInstallStep.Confirm)
        assertEquals(AppInstallStep.Permissions, (installer.pending.value as PendingApp).step)
        advanceUntilIdle()
        assertEquals(emptyList(), target.sideloads)
    }

    @Test
    fun aFreshInstallStartsAtTheDefaultsWhateverRowsAreStored() = runTest {
        val target = FakeTarget().apply {
            settings[appId to Network] = Allow
            settings[appId to Location] = Allow
            settings[appId to PermanentWatchId] = Allow
        }
        val installer = installer(target)
        installer.offerApp { copied() }
        advanceUntilIdle()
        val app = installer.pending.value as PendingApp
        assertNull(app.replaces)
        assertEquals(FollowGlobal, app.network)
        assertEquals(FollowGlobal, app.location)
        assertNull(app.permanentWatchId)
        installer.advance()
        installer.advance()
        advanceUntilIdle()
        assertEquals(FollowGlobal, target.sideloads.single().second[PermanentWatchId])
    }

    @Test
    fun aLanguagePackReadyOnlyAfterTheDeadlineIsDeleted() = runTest {
        val installer = installer(FakeTarget())
        val copying = CompletableDeferred<IncomingCopy>()
        installer.offerLanguagePack("fr.pbl") { withContext(NonCancellable) { copying.await() } }
        advanceTimeBy(INCOMING_FILE_DEADLINE + 1.seconds)
        val late = copied()
        copying.complete(late)
        advanceUntilIdle()
        assertNull(installer.pending.value)
        assertFalse(SystemFileSystem.exists(late.file), "a language pack ready after the deadline was kept")
    }

    @Test
    fun anAppReadyOnlyAfterTheDeadlineIsDeleted() = runTest {
        val gate = CompletableDeferred<Unit>()
        val installer = installer(FakeTarget().apply { lookupGate = gate })
        val copy = copied()
        installer.offerApp { copy }
        advanceTimeBy(INCOMING_FILE_DEADLINE + 1.seconds)
        gate.complete(Unit)
        advanceUntilIdle()
        assertNull(installer.pending.value)
        assertFalse(SystemFileSystem.exists(copy.file), "an app ready after the deadline was kept")
    }

    @Test
    fun aCopyStillRunningAtTheDeadlineIsDroppedAndFreesTheSteps() = runTest {
        val installer = installer(FakeTarget())
        val messages = messages(installer)
        val copying = CompletableDeferred<IncomingCopy>()
        // NonCancellable stands in for a provider read, which cancellation does not stop.
        installer.offerApp { withContext(NonCancellable) { copying.await() } }
        advanceTimeBy(INCOMING_FILE_DEADLINE + 1.seconds)
        assertNull(installer.pending.value)
        assertEquals(listOf(COULD_NOT_OPEN_FILE_MESSAGE), messages)
        assertTrue(installer.offerApp { copied() }, "the steps stayed taken")
        advanceUntilIdle()
        installer.cancel()

        val late = copied()
        copying.complete(late)
        advanceUntilIdle()
        assertNull(installer.pending.value)
        assertFalse(SystemFileSystem.exists(late.file), "a copy that finished late was kept")
    }

    @Test
    fun aBlankNameIsShownAsNoName() = runTest {
        val installer = installer(FakeTarget(), readApp = { info().copy(longName = " ", shortName = "\u202E") })
        installer.offerApp { copied() }
        advanceUntilIdle()
        assertEquals("(no name)", (installer.pending.value as PendingApp).title)
    }

    @Test
    fun companionNamesThatDifferOnlyPastTheCutStaySeparate() = runTest {
        val stem = "com.example." + "a".repeat(MAX_PACKAGE_CHARS)
        val installer = installer(FakeTarget(), readApp = { info(companions = listOf(stem + "one", stem + "two")) })
        installer.offerApp { copied() }
        advanceUntilIdle()
        assertEquals(2, (installer.pending.value as PendingApp).companions.size)
    }

    @Test
    fun shownTextDropsFormatAndControlCharactersAndIsCapped() {
        assertEquals("Clock Replace Settings?", shownText("Clock\n\u202EReplace Settings?"))
        assertEquals("a b", shownText("a\u2028b\u0000"))
        assertEquals("ab", shownText("a\u061Cb\uFFF9"))
        assertEquals("e" + "\u0301".repeat(MAX_MARKS_IN_A_ROW) + "x", shownText("e" + "\u0301".repeat(40) + "x"))
        val long = "x".repeat(MAX_SHOWN_CHARS + 5)
        assertEquals("x".repeat(MAX_SHOWN_CHARS) + "...", shownText(long))
        val emoji = "x".repeat(MAX_SHOWN_CHARS - 1) + "\uD83D\uDE00" + "x"
        assertEquals("x".repeat(MAX_SHOWN_CHARS - 1) + "...", shownText(emoji))
    }

    @Test
    fun aFileFailingTheFileChecksIsRefusedWithItsReason() = runTest {
        mapOf(
            PbwRefusal.BinaryNamesAnotherApp to DIFFERENT_APP_MESSAGE,
            PbwRefusal.CodeTooLarge to APP_TOO_LARGE_MESSAGE,
            PbwRefusal.MetadataTooLarge to APP_TOO_LARGE_MESSAGE,
            PbwRefusal.Unreadable to NOT_AN_APP_MESSAGE,
        ).forEach { (refusal, message) ->
            val installer = installer(FakeTarget(), refusal = refusal)
            val messages = messages(installer)
            val copy = copied()
            installer.offerApp { copy }
            advanceUntilIdle()
            assertNull(installer.pending.value)
            assertFalse(SystemFileSystem.exists(copy.file))
            assertEquals(listOf(message), messages)
        }
    }

    @Test
    fun anInstalledAppWhoseTitleCleansToNothingIsShownAsNoName() = runTest {
        val target = FakeTarget().apply { installed[appId] = InstalledApp("\u202E\u200B", "1.0") }
        val installer = installer(target)
        installer.offerApp { copied() }
        advanceUntilIdle()
        assertEquals("(no name)", (installer.pending.value as PendingApp).replaces?.title)
    }

    @Test
    fun runsOfSpacesBecomeOne() {
        assertEquals("Clock Checked by Gravel", shownText("Clock" + " ".repeat(60) + "Checked by Gravel"))
        assertEquals("a b c", shownText("a\u00A0\u00A0\u3000b \n c"))
    }

    @Test
    fun blankDrawnCharactersCountAsSpaces() {
        assertEquals("Clock Checked by Gravel", shownText("Clock" + "\u2800 ".repeat(30) + "Checked by Gravel"))
        "\u2800\u115F\u1160\u3164\uFFA0".forEach { assertEquals("a b", shownText("a$it${it}b"), "U+${it.code.toString(16)}") }
    }

    @Test
    fun anInvisibleLongNameFallsBackToTheShortName() = runTest {
        val installer = installer(FakeTarget(), readApp = { info().copy(longName = "\u202E\u200B", shortName = "Clk") })
        installer.offerApp { copied() }
        advanceUntilIdle()
        assertEquals("Clk", (installer.pending.value as PendingApp).title)
    }

    @Test
    fun companionPackageNamesShowInFull() = runTest {
        val long = "com.example." + "a".repeat(150)
        val installer = installer(FakeTarget(), readApp = { info(companions = listOf(long)) })
        installer.offerApp { copied() }
        advanceUntilIdle()
        assertEquals(listOf(long), (installer.pending.value as PendingApp).companions)
    }

    @Test
    fun charactersOutsideTheBasicPlaneCountTowardTheMarkRun() {
        val stacked = shownText("e" + ("\u0301".repeat(4) + "\uDB40\uDD00").repeat(16))
        assertEquals(MAX_MARKS_IN_A_ROW, stacked.count { it == '\u0301' })
        assertFalse(stacked.any { it == '\uDB40' }, "plane 14 kept")
        assertEquals("ab", shownText("a\uDB40\uDC41b"))
        assertEquals("\uD83D\uDE00".repeat(MAX_MARKS_IN_A_ROW), shownText("\uD83D\uDE00".repeat(6)))
        assertEquals("Clock \uD83D\uDD50", shownText("Clock \uD83D\uDD50"))
    }

    @Test
    fun aMessageSentBeforeAnyoneCollectsIsKept() = runTest {
        val installer = installer(FakeTarget())
        installer.offerApp { IncomingCopy.TooLarge }
        advanceUntilIdle()
        assertEquals(FILE_TOO_LARGE_MESSAGE, installer.messages.first())
    }

    @Test
    fun anOfferGivesUpAtTheTimeItIsGiven() = runTest {
        val installer = installer(FakeTarget())
        val messages = messages(installer)
        installer.offerApp(within = 5.seconds) { CompletableDeferred<IncomingCopy>().await() }
        advanceTimeBy(4.seconds)
        assertEquals(emptyList(), messages)
        advanceTimeBy(2.seconds)
        assertEquals(listOf(COULD_NOT_OPEN_FILE_MESSAGE), messages)
        assertTrue(installer.offerApp { copied() })
        advanceUntilIdle()
        installer.cancel()
    }

    // A picked file's source that records whether it was closed.
    private class PickedSource : RawSource {
        var closed = false
        override fun readAtMostTo(sink: Buffer, byteCount: Long): Long = -1
        override fun close() {
            closed = true
        }
    }

    private fun picked(source: PickedSource) = DocumentAttachment("app.pbw", null, source.buffered(), 0)

    @Test
    fun aPickedFileIsCopiedFromItsOwnSource() = runTest {
        val installer = installer(FakeTarget())
        val file = picked(PickedSource())
        var copiedFrom: RawSource? = null
        installer.offerPickedApp(listOf(file)) { copiedFrom = it; copied() }
        advanceUntilIdle()
        assertSame(file.source, copiedFrom)
        assertIs<PendingApp>(installer.pending.value)
    }

    @Test
    fun onlyTheFirstPickedFileIsOfferedAndTheOthersAreClosed() = runTest {
        val installer = installer(FakeTarget())
        val first = PickedSource()
        val second = PickedSource()
        val firstFile = picked(first)
        var copiedFrom: RawSource? = null
        installer.offerPickedApp(listOf(firstFile, picked(second))) { copiedFrom = it; copied() }
        advanceUntilIdle()
        assertSame(firstFile.source, copiedFrom)
        assertTrue(second.closed)
        assertFalse(first.closed)
    }

    @Test
    fun aPickThatOpenedNothingSaysSoAndACanceledPickSaysNothing() = runTest {
        val installer = installer(FakeTarget())
        val messages = messages(installer)
        installer.offerPickedApp(null) { error("nothing was picked") }
        installer.offerPickedApp(emptyList()) { error("nothing could be opened") }
        advanceUntilIdle()
        assertEquals(listOf(COULD_NOT_OPEN_FILE_MESSAGE), messages)
        assertNull(installer.pending.value)
    }

    @Test
    fun aPickTurnedAwayClosesItsSource() = runTest {
        val installer = installer(FakeTarget())
        installer.offerApp { copied() }
        advanceUntilIdle()
        val source = PickedSource()
        installer.offerPickedApp(listOf(picked(source))) { error("the second file must not be copied") }
        assertTrue(source.closed)
    }
}
