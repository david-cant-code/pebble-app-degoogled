package io.rebble.libpebblecommon.js

import android.content.Context
import android.content.SharedPreferences
import com.russhwolf.settings.Settings
import com.russhwolf.settings.SharedPreferencesSettings
import io.rebble.libpebblecommon.connection.AppContext

internal actual fun createJSSettings(
    appContext: AppContext,
    id: String
): Settings = SharedPreferencesSettings(jsSettingsPreferences(appContext.context, id))

// Gravel: apart, for InstalledWatchappData.
internal fun jsSettingsPreferences(context: Context, id: String): SharedPreferences =
    context.getSharedPreferences("${context.packageName}_pkjs_$id", Context.MODE_PRIVATE)
