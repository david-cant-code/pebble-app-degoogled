package coredevices.pebble

import com.eygraber.uri.Uri
import io.rebble.libpebblecommon.connection.AppContext

actual fun readNameFromContentUri(appContext: AppContext, uri: Uri): String? = uri.lastPathSegment
