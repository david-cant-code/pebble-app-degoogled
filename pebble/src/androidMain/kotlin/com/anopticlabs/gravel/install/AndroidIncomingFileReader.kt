package com.anopticlabs.gravel.install

import co.touchlab.kermit.Logger
import com.anopticlabs.gravel.content.isOtherAppsContentUri
import com.anopticlabs.gravel.music.ownProviderAuthorities
import com.eygraber.uri.Uri
import com.eygraber.uri.toAndroidUri
import coredevices.pebble.readNameFromContentUri
import io.rebble.libpebblecommon.connection.AppContext
import kotlinx.coroutines.withContext
import kotlinx.io.RawSource
import kotlinx.io.asSource
import java.io.InputStream

private val logger = Logger.withTag("AndroidIncomingFileReader")

/**
 * Reads other apps' content links only: never a file: link, and never one served by Gravel's own providers.
 * [openStream] opens an accepted link; tests pass their own.
 */
class AndroidIncomingFileReader(
    private val appContext: AppContext,
    private val openStream: (android.net.Uri) -> InputStream? = { appContext.context.contentResolver.openInputStream(it) },
) : IncomingFileReader {
    private val ownAuthorities by lazy { ownProviderAuthorities(appContext.context) }

    override fun accepts(uri: Uri): Boolean {
        val link = uri.toAndroidUri()
        return isOtherAppsContentUri(link.scheme, link.authority, ownAuthorities)
    }

    override suspend fun displayName(uri: Uri): String? {
        if (!accepts(uri)) return null
        return withContext(INTAKE_DISPATCHER) { readNameFromContentUri(appContext, uri) }
    }

    override suspend fun open(uri: Uri): RawSource? {
        if (!accepts(uri)) return null
        val stream = openUnlessCanceled(INTAKE_DISPATCHER) {
            try {
                openStream(uri.toAndroidUri())
            } catch (e: Exception) {
                logger.w(e) { "Couldn't open an incoming file" }
                null
            }
        }
        return stream?.asSource()
    }
}
