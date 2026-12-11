package coredevices.pebble

import android.provider.OpenableColumns
import co.touchlab.kermit.Logger
import com.eygraber.uri.Uri
import com.eygraber.uri.toAndroidUri
import io.rebble.libpebblecommon.connection.AppContext

private val logger = Logger.withTag("PebbleDeepLinkHandler")

actual fun readNameFromContentUri(appContext: AppContext, uri: Uri): String? {
    try {
        val cursor = appContext.context.contentResolver.query(
            uri.toAndroidUri(),
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )

        cursor?.use {
            if (it.moveToFirst()) {
                val displayNameIndex = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (displayNameIndex != -1) {
                    return it.getString(displayNameIndex)
                }
            }
        }
    } catch (e: Exception) {
        logger.e(e) { "readNameFromContentUri" }
    }
    return null
}
