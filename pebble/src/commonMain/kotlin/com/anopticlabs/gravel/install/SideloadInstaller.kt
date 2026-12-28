package com.anopticlabs.gravel.install

import DocumentAttachment
import co.touchlab.kermit.Logger
import com.anopticlabs.gravel.concurrent.Deadlined
import com.anopticlabs.gravel.concurrent.awaitWithin
import com.anopticlabs.gravel.locker.BUILT_IN_WATCH_APP_IDS
import com.anopticlabs.gravel.locker.PbwRefusal
import com.anopticlabs.gravel.locker.gravelRefusal
import io.rebble.libpebblecommon.connection.ConnectedPebble
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import io.rebble.libpebblecommon.disk.pbw.PbwApp
import io.rebble.libpebblecommon.locker.PermissionSetting
import io.rebble.libpebblecommon.metadata.pbw.appinfo.PbwAppInfo
import io.rebble.libpebblecommon.pebblekit.PebbleKitSurface
import io.rebble.libpebblecommon.pebblekit.pebbleKitSurface
import io.rebble.libpebblecommon.util.stripBidiIsolates
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.RawSource
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.uuid.Uuid

private val logger = Logger.withTag("SideloadInstaller")

const val FINISH_CURRENT_INSTALL_MESSAGE = "Finish or cancel the current install first."
const val NOT_AN_APP_MESSAGE = "This file isn't a watchface or app Gravel can read."
const val DIFFERENT_APP_MESSAGE = "Parts of this file name a different app, so Gravel won't install it."
const val APP_TOO_LARGE_MESSAGE = "This app is too large to install."
const val BUILT_IN_APP_MESSAGE = "This file says it is one of the watch's built-in apps, so Gravel won't install it."
const val NO_LANGUAGE_WATCH_MESSAGE = "Failed to load language pack: no connected watch"
const val INSTALLING_LANGUAGE_PACK_MESSAGE = "Installing language pack..."

/** Longest app, developer or file name the steps show; a longer one is cut there and ends in "...". */
const val MAX_SHOWN_CHARS = 100

/** Longest companion package name the steps show; a longer one is cut there and ends in "...". */
const val MAX_PACKAGE_CHARS = 256

/** Most combining marks, or characters outside the Basic Multilingual Plane, shown in a row. */
const val MAX_MARKS_IN_A_ROW = 4

/** What the install steps read from the watch library and hand to it. */
interface SideloadTarget {
    suspend fun installedApp(id: Uuid): InstalledApp?
    suspend fun permissionSetting(id: Uuid, type: LockerAppPermissionType): PermissionSetting
    fun classicPebbleKitOn(): Boolean
    suspend fun sideload(file: Path, permissions: Map<LockerAppPermissionType, PermissionSetting>): Boolean

    /** The first connected watch that takes language packs. */
    fun languageWatch(): LanguageWatch?

    /** False when the watch [watchId] is no longer connected. */
    fun installLanguagePack(watchId: String, file: Path, name: String): Boolean
}

data class InstalledApp(val title: String, val version: String?)

data class LanguageWatch(val id: String, val name: String)

sealed interface PendingInstall {
    val file: Path
}

enum class AppInstallStep { Confirm, Permissions, Companions }

data class PendingApp(
    override val file: Path,
    val title: String,
    val developer: String,
    val version: String,
    val watchface: Boolean,
    val replaces: InstalledApp?,
    val network: PermissionSetting,
    val location: PermissionSetting,
    /** Null unless the app it replaces has its permanent watch ID on. */
    val permanentWatchId: PermissionSetting?,
    /** The companion packages the file names, as shown. */
    val companions: List<String>,
    /** Whether the app's phone-side messages go through PebbleKit 2, by the same rule the sessions use. */
    val usesPebbleKit2: Boolean,
    val classicPebbleKitOn: Boolean,
    val step: AppInstallStep,
) : PendingInstall {
    val hasCompanionStep: Boolean get() = usesPebbleKit2 || classicPebbleKitOn
}

data class PendingLanguagePack(
    override val file: Path,
    val shownName: String,
    val watch: LanguageWatch,
) : PendingInstall

/**
 * The steps before Gravel installs a file it was handed. An app gets three: confirm the install, confirm its
 * permissions, and acknowledge the apps on the phone that can talk to it, the last only when [PendingApp.hasCompanionStep].
 * A language pack gets the first. One file's steps run at a time; Cancel deletes the file and changes nothing else.
 */
class SideloadInstaller(
    private val target: SideloadTarget,
    private val scope: CoroutineScope,
    private val readApp: (Path) -> PbwAppInfo = { PbwApp(it).info },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val refusal: (Path) -> PbwRefusal? = { PbwApp(it).gravelRefusal() },
) {
    private val _pending = MutableStateFlow<PendingInstall?>(null)
    val pending: StateFlow<PendingInstall?> = _pending.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)

    /** Messages about files Gravel is handed; up to 64 sent before anything collects wait for the first collector. */
    val messages: Flow<String> = _messages.receiveAsFlow()

    // Taken when an offer starts, before its copy, and released once that offer is shown and its steps end, or it ends
    // without being shown. An offer made while it is taken is turned away.
    private val busy = MutableStateFlow(false)

    fun showMessage(message: String) {
        _messages.trySend(message)
    }

    /**
     * Copies an app file with [copy] and shows its steps, then calls [onShown], if that takes less than [within]; false,
     * with a message, while another file holds them.
     */
    fun offerApp(
        within: Duration = INCOMING_FILE_DEADLINE,
        onShown: () -> Unit = {},
        copy: suspend () -> IncomingCopy,
    ): Boolean = offer(within, onShown) { prepareApp(copy()) }

    /**
     * The Locker's Sideload App pick: nothing for a canceled pick (null), a message when nothing picked could be
     * opened (an empty list), otherwise [offerApp] for the first file, whose source is closed if it is turned away. The
     * other files' sources are closed.
     */
    fun offerPickedApp(picked: List<DocumentAttachment>?, copy: suspend (RawSource) -> IncomingCopy) {
        if (picked == null) return
        picked.drop(1).forEach { it.source.close() }
        val file = picked.firstOrNull() ?: return showMessage(COULD_NOT_OPEN_FILE_MESSAGE)
        if (!offerApp { copy(file.source) }) file.source.close()
    }

    /** As [offerApp], for a language pack named [name]. */
    fun offerLanguagePack(
        name: String,
        within: Duration = INCOMING_FILE_DEADLINE,
        onShown: () -> Unit = {},
        copy: suspend () -> IncomingCopy,
    ): Boolean = offer(within, onShown) { prepareLanguagePack(name, copy()) }

    private fun offer(within: Duration, onShown: () -> Unit, prepare: suspend () -> PendingInstall?): Boolean {
        if (!busy.compareAndSet(expect = false, update = true)) {
            showMessage(FINISH_CURRENT_INSTALL_MESSAGE)
            return false
        }
        scope.launch {
            var shown: PendingInstall? = null
            try {
                when (val prepared = awaitWithin(scope, within, onLate = { delete(it.file) }, prepare)) {
                    is Deadlined.Done -> shown = prepared.value
                    Deadlined.TimedOut -> showMessage(COULD_NOT_OPEN_FILE_MESSAGE)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.w(e) { "Couldn't prepare an install" }
                showMessage(COULD_NOT_OPEN_FILE_MESSAGE)
            } finally {
                if (shown == null) {
                    busy.value = false
                } else {
                    _pending.value = shown
                    onShown()
                }
            }
        }
        return true
    }

    private suspend fun prepareApp(copy: IncomingCopy): PendingApp? {
        val file = copiedFile(copy) ?: return null
        try {
            val info = try {
                withContext(ioDispatcher) { readApp(file) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.w(e) { "Couldn't read an app file" }
                null
            }
            val id = info?.uuid?.let(Uuid::parseOrNull)
            if (info == null || id == null) return refuse(file, NOT_AN_APP_MESSAGE)
            if (id in BUILT_IN_WATCH_APP_IDS) return refuse(file, BUILT_IN_APP_MESSAGE)
            when (withContext(ioDispatcher) { refusal(file) }) {
                PbwRefusal.BinaryNamesAnotherApp -> return refuse(file, DIFFERENT_APP_MESSAGE)
                PbwRefusal.CodeTooLarge, PbwRefusal.MetadataTooLarge -> return refuse(file, APP_TOO_LARGE_MESSAGE)
                PbwRefusal.Unreadable -> return refuse(file, NOT_AN_APP_MESSAGE)
                null -> Unit
            }
            val replaces = target.installedApp(id)
            suspend fun startingSetting(type: LockerAppPermissionType) =
                if (replaces == null) PermissionSetting.FollowGlobal else target.permissionSetting(id, type)
            return PendingApp(
                file = file,
                title = shownText(info.longName).ifEmpty { shownText(info.shortName) }.ifEmpty { "(no name)" },
                developer = shownText(info.companyName),
                version = shownText(info.versionLabel),
                watchface = info.watchapp.watchface,
                replaces = replaces?.let { InstalledApp(shownText(it.title).ifEmpty { "(no name)" }, it.version?.let(::shownText)) },
                network = startingSetting(LockerAppPermissionType.Network),
                location = startingSetting(LockerAppPermissionType.Location),
                permanentWatchId = startingSetting(LockerAppPermissionType.PermanentWatchId)
                    .takeIf { it == PermissionSetting.Allow },
                companions = info.companionApp?.android?.apps.orEmpty()
                    .mapNotNull { it.pkg }
                    .distinct()
                    .map { shownText(it, MAX_PACKAGE_CHARS).ifEmpty { "(no name)" } },
                usesPebbleKit2 = info.pebbleKitSurface() == PebbleKitSurface.PebbleKit2,
                classicPebbleKitOn = target.classicPebbleKitOn(),
                step = AppInstallStep.Confirm,
            )
        } catch (e: Throwable) {
            delete(file)
            throw e
        }
    }

    private fun prepareLanguagePack(name: String, copy: IncomingCopy): PendingLanguagePack? {
        val file = copiedFile(copy) ?: return null
        val watch = target.languageWatch() ?: return refuse(file, NO_LANGUAGE_WATCH_MESSAGE)
        return PendingLanguagePack(file, shownText(name).ifEmpty { "(no name)" }, watch)
    }

    private fun copiedFile(copy: IncomingCopy): Path? = when (copy) {
        is IncomingCopy.Copied -> copy.file
        IncomingCopy.TooLarge -> null.also { showMessage(FILE_TOO_LARGE_MESSAGE) }
        IncomingCopy.Unreadable -> null.also { showMessage(COULD_NOT_OPEN_FILE_MESSAGE) }
    }

    private fun refuse(file: Path, message: String): Nothing? {
        delete(file)
        showMessage(message)
        return null
    }

    /** Step 2's choice for [type]; ignored at the other steps. */
    fun setPermission(type: LockerAppPermissionType, setting: PermissionSetting) {
        _pending.update { app ->
            if (app !is PendingApp || app.step != AppInstallStep.Permissions) return@update app
            when (type) {
                LockerAppPermissionType.Network -> app.copy(network = setting)
                LockerAppPermissionType.Location -> app.copy(location = setting)
                // Turning it on for an app that has it off asks first, on the app's page.
                LockerAppPermissionType.PermanentWatchId ->
                    if (app.permanentWatchId == null) app else app.copy(permanentWatchId = setting)
            }
        }
    }

    /** Step [from]'s confirm button: the next step, or the install after the last; ignored once the step moved on. */
    fun next(from: AppInstallStep) {
        val app = _pending.value as? PendingApp ?: return
        if (app.step != from) return
        when {
            app.step == AppInstallStep.Confirm -> _pending.compareAndSet(app, app.copy(step = AppInstallStep.Permissions))
            app.step == AppInstallStep.Permissions && app.hasCompanionStep ->
                _pending.compareAndSet(app, app.copy(step = AppInstallStep.Companions))
            else -> install(app)
        }
    }

    private fun install(app: PendingApp) {
        if (!_pending.compareAndSet(app, null)) return
        busy.value = false
        scope.launch {
            try {
                target.sideload(
                    app.file,
                    mapOf(
                        LockerAppPermissionType.Network to app.network,
                        LockerAppPermissionType.Location to app.location,
                        LockerAppPermissionType.PermanentWatchId to (app.permanentWatchId ?: PermissionSetting.FollowGlobal),
                    ),
                )
            } finally {
                delete(app.file)
            }
        }
    }

    fun installLanguagePack() {
        val pack = _pending.value as? PendingLanguagePack ?: return
        if (!_pending.compareAndSet(pack, null)) return
        busy.value = false
        if (target.installLanguagePack(pack.watch.id, pack.file, pack.shownName)) {
            showMessage(INSTALLING_LANGUAGE_PACK_MESSAGE)
        } else {
            delete(pack.file)
            showMessage(NO_LANGUAGE_WATCH_MESSAGE)
        }
    }

    fun cancel() {
        val install = _pending.value ?: return
        if (!_pending.compareAndSet(install, null)) return
        delete(install.file)
        busy.value = false
    }

    private fun delete(file: Path) {
        try {
            SystemFileSystem.delete(file, mustExist = false)
        } catch (e: Exception) {
            logger.w(e) { "Couldn't delete an incoming file" }
        }
    }
}

/** The braille blank and the Hangul fillers: not spaces by category, but fonts may draw them as blank space. */
internal const val BLANK_DRAWN_CHARS = "\u2800\u115F\u1160\u3164\uFFA0"

/**
 * [text] as the steps show it: Basic Multilingual Plane format characters (every bidi control among them) and
 * U+E0000-E0FFF (tags, variation selectors) dropped; control characters, line breaks, other spaces and
 * [BLANK_DRAWN_CHARS] as one space per run; at most [MAX_MARKS_IN_A_ROW] nonspacing or enclosing marks or characters
 * outside the Basic Multilingual Plane in a row, a run ended only by another character; at most [maxChars]
 * characters, followed by "..." when it was longer.
 */
internal fun shownText(text: String, maxChars: Int = MAX_SHOWN_CHARS): String {
    val source = stripBidiIsolates(text).orEmpty()
    val cleaned = buildString {
        var run = 0
        var i = 0
        while (i < source.length) {
            val c = source[i]
            val pair = c.isHighSurrogate() && i + 1 < source.length && source[i + 1].isLowSurrogate()
            val category = c.category
            when {
                pair -> {
                    // Category is unknown in common code; plane 14 starts at high surrogate U+DB40.
                    if (c !in '\uDB40'..'\uDB43' && run++ < MAX_MARKS_IN_A_ROW) append(c).append(source[i + 1])
                    i++
                }
                category == CharCategory.FORMAT || category == CharCategory.SURROGATE -> Unit
                category == CharCategory.NON_SPACING_MARK || category == CharCategory.ENCLOSING_MARK ->
                    if (run++ < MAX_MARKS_IN_A_ROW) append(c)
                c.isISOControl() || category == CharCategory.LINE_SEPARATOR || category == CharCategory.PARAGRAPH_SEPARATOR ||
                    category == CharCategory.SPACE_SEPARATOR || c in BLANK_DRAWN_CHARS -> {
                    if (lastOrNull() != ' ') append(' ')
                    run = 0
                }
                else -> {
                    append(c)
                    run = 0
                }
            }
            i++
        }
    }.trim()
    if (cleaned.length <= maxChars) return cleaned
    val cut = if (cleaned[maxChars - 1].isHighSurrogate()) maxChars - 1 else maxChars
    return cleaned.take(cut).trimEnd() + "..."
}

class LibPebbleSideloadTarget(private val libPebble: LibPebble) : SideloadTarget {
    override suspend fun installedApp(id: Uuid): InstalledApp? =
        libPebble.getLockerApp(id).first()?.properties?.let { InstalledApp(it.title, it.version) }

    override suspend fun permissionSetting(id: Uuid, type: LockerAppPermissionType): PermissionSetting =
        libPebble.watchappPermissionSetting(id, type).first()

    override fun classicPebbleKitOn(): Boolean = libPebble.config.value.watchConfig.classicPebbleKitEnabled

    override suspend fun sideload(file: Path, permissions: Map<LockerAppPermissionType, PermissionSetting>): Boolean =
        libPebble.sideloadAppWithPermissions(file, permissions)

    override fun languageWatch(): LanguageWatch? =
        libPebble.watches.value.firstOrNull { it is ConnectedPebble.Language }
            ?.let { LanguageWatch(it.identifier.asString, shownText(it.displayName())) }

    override fun installLanguagePack(watchId: String, file: Path, name: String): Boolean {
        val watch = libPebble.watches.value
            .firstOrNull { it.identifier.asString == watchId && it is ConnectedPebble.Language } as? ConnectedPebble.Language
            ?: return false
        watch.installLanguagePack(file, name)
        return true
    }
}
