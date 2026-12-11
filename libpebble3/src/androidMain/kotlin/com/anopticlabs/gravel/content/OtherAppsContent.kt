package com.anopticlabs.gravel.content

/**
 * Whether a link is a content link served by another app: content links only, and none served by this app's own
 * providers ([ownAuthorities], from `ownProviderAuthorities`), in any letter case. The authority's `userId@` prefix is
 * dropped first, as provider lookup does (android16-release, ContextImpl.ApplicationContentResolver.acquireProvider,
 * ContentProvider.getAuthorityWithoutUserId).
 */
fun isOtherAppsContentUri(scheme: String?, authority: String?, ownAuthorities: Set<String>): Boolean {
    if (scheme != "content" || authority == null) return false
    val provider = authority.substringAfterLast('@')
    return provider.isNotEmpty() && ownAuthorities.none { it.equals(provider, ignoreCase = true) }
}
