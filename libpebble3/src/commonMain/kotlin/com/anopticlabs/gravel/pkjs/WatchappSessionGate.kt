package com.anopticlabs.gravel.pkjs

import co.touchlab.kermit.Logger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** Keeps, across restarts, which watches still hold what a reset app saved there. */
interface WatchesToClearStore {
    fun load(): Map<Uuid, Set<String>>

    /** Throws an [IOException] when [watches] may not be stored. */
    suspend fun save(watches: Map<Uuid, Set<String>>)
}

/**
 * Keeps a watchapp's phone-side sessions out while the app is being reset, and out of each watch that still holds what
 * the app saved before the reset: a session saves the app's data as it ends, and the watch can send its copy back.
 * Watches are named by their transport identifier.
 */
class WatchappSessionGate(private val store: WatchesToClearStore) {
    private data class State(
        val toClear: Map<Uuid, Set<String>>,
        val resetting: Set<Uuid> = emptySet(),
        val sessions: Map<Any, Uuid> = emptyMap(),
        /** The name now used for a watch, by its other names. */
        val currentNames: Map<String, String> = emptyMap(),
        val closedFaces: Set<Pair<Uuid, String>> = emptySet(),
        val unstored: Boolean = false,
    ) {
        fun keepsOut(app: Uuid, watch: String) = app in resetting || watch in toClear[app].orEmpty()
    }

    // Read at first use, because the store reads a file.
    private val state by lazy { MutableStateFlow(State(store.load())) }
    private val changing = Mutex()

    /** [running] as a session on [watch] may follow it: null while the running app is kept out. */
    fun allowed(running: Flow<Uuid?>, watch: String): Flow<Uuid?> =
        combine(running, state) { app, now -> app?.takeUnless { now.keepsOut(it, watch) } }

    fun allowedNow(running: Uuid?, watch: String): Uuid? = running?.takeUnless { state.value.keepsOut(it, watch) }

    suspend fun awaitAllowed(app: Uuid, watch: String) {
        state.first { !it.keepsOut(app, watch) }
    }

    /** Registers [session] for [app], unless the app is kept out. Call [leave] once the session has stopped. */
    fun tryEnter(session: Any, app: Uuid, watch: String): Boolean {
        while (true) {
            val now = state.value
            if (now.keepsOut(app, watch)) return false
            if (state.compareAndSet(now, now.copy(sessions = now.sessions + (session to app)))) return true
        }
    }

    fun leave(session: Any) = state.update { it.copy(sessions = it.sessions - session) }

    /** Runs [block] with no session of [app] on any watch. Returns null without running it when one does not stop. */
    suspend fun <T : Any> withoutSessions(app: Uuid, block: suspend () -> T): T? {
        state.update { it.copy(resetting = it.resetting + app) }
        try {
            withTimeoutOrNull(STOP_TIMEOUT) { state.first { app !in it.sessions.values } } ?: return null
            return block()
        } finally {
            state.update { it.copy(resetting = it.resetting - app) }
        }
    }

    fun appsToClear(watch: String): Flow<Set<Uuid>> =
        state.map { now -> now.toClear.filterValues { watch in it }.keys }.distinctUntilChanged()

    suspend fun requireClear(app: Uuid, watches: Set<String>) = changing.withLock {
        val now = state.value
        val named = now.toClear[app].orEmpty() + watches.map { now.currentNames[it] ?: it }
        change(if (watches.isEmpty()) now.toClear else now.toClear + (app to named))
    }

    /** Says that [watch] is also known as [others], so that one clear is enough for whatever it is noted as. */
    suspend fun sameWatch(watch: String, others: Set<String>) = changing.withLock {
        state.update { now ->
            now.copy(
                currentNames = now.currentNames - watch + others.associateWith { watch },
                closedFaces = now.closedFaces.map { (face, name) -> face to (if (name in others) watch else name) }.toSet(),
            )
        }
        val toClear = state.value.toClear
        val renamed = toClear.mapValues { (_, watches) -> watches.map { if (it in others) watch else it }.toSet() }
        if (renamed != toClear) changeAnyway(renamed)
    }

    suspend fun cleared(app: Uuid, watch: String) = changing.withLock {
        val toClear = state.value.toClear
        val left = toClear[app].orEmpty() - watch
        changeAnyway(if (left.isEmpty()) toClear - app else toClear + (app to left))
    }

    /** Keeps trying to store what [cleared] or [sameWatch] could not. A restart before that clears a watch once more. */
    suspend fun storeUnstored() {
        while (true) {
            state.first { it.unstored }
            delay(STORE_AGAIN_DELAY)
            changing.withLock { if (state.value.unstored) changeAnyway(state.value.toClear) }
        }
    }

    private suspend fun changeAnyway(toClear: Map<Uuid, Set<String>>) = try {
        change(toClear)
    } catch (e: IOException) {
        logger.w { "Could not store which watches to clear (${e::class.simpleName})" }
        state.update { it.copy(toClear = toClear, unstored = true) }
    }

    private suspend fun change(toClear: Map<Uuid, Set<String>>) {
        store.save(toClear)
        state.update { it.copy(toClear = toClear, unstored = false) }
    }

    /** The watchfaces a clear closed on [watch] and did not start again yet, as far as this process knows. */
    fun closedFaces(watch: String): Set<Uuid> = state.value.closedFaces.filter { it.second == watch }.map { it.first }.toSet()

    fun noteClosedFace(app: Uuid, watch: String) = state.update { it.copy(closedFaces = it.closedFaces + (app to watch)) }

    fun forgetClosedFace(app: Uuid, watch: String) = state.update { it.copy(closedFaces = it.closedFaces - (app to watch)) }

    private companion object {
        /** Longer than a session's last save may take (WebViewJsRunner.persistLocalStorage). */
        val STOP_TIMEOUT = 30.seconds
        val STORE_AGAIN_DELAY = 30.seconds
        val logger = Logger.withTag("WatchappSessionGate")
    }
}
