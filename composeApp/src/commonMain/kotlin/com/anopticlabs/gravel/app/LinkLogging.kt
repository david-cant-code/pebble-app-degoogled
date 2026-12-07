package com.anopticlabs.gravel.app

import androidx.navigation.NavUri
import com.eygraber.uri.Uri

/** What the log keeps of an incoming link: its scheme and host, never its path, query or fragment. */
fun linkForLog(link: String?): String {
    val uri = link?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return "(no link)"
    // uri-kmp 0.0.21: StringUri.scheme is the text before the first ':'; AbstractHierarchicalUri.host is percent-decoded
    // (UriCodec.decode), so it is encoded again.
    val scheme = uri.scheme?.takeIf(::isScheme) ?: return "(no scheme)"
    return "$scheme://${Uri.encode(uri.host.orEmpty())}"
}

/** A navigation route for the log: a link through [linkForLog], a typed route as itself. */
fun routeForLog(route: Any): String = if (route is NavUri) linkForLog(route.toString()) else route.toString()

// RFC 3986 section 3.1: a letter, then letters, digits, '+', '-' or '.'.
private fun isScheme(text: String): Boolean =
    text.isNotEmpty() && text[0].isAsciiLetter() && text.all { it.isAsciiLetter() || it in '0'..'9' || it in "+-." }

private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'
