package com.anopticlabs.gravel.pebblekit

/** The connector to a PebbleKit 2 session's companion, and the watch identifier made for that package. */
internal class CompanionListener<C>(val connector: C, val watchId: String)

/**
 * Connects to the first of [companions] with a listener service, which is the one the library
 * binds to when it is given them all (pebblekit2 1.1.0, DefaultPebbleListenerConnector.connector).
 * [connect] gets that package alone, because a connector chooses again at each new binding. Null
 * when none has a listener or [watchIdFor] has no identifier for it.
 */
internal fun <C> companionListener(
    companions: List<String>,
    hasListener: (packageName: String) -> Boolean,
    watchIdFor: (packageName: String) -> String?,
    connect: (packageNames: List<String>) -> C,
): CompanionListener<C>? {
    val packageName = companions.firstOrNull(hasListener) ?: return null
    return watchIdFor(packageName)?.let { CompanionListener(connect(listOf(packageName)), it) }
}
