package com.anopticlabs.gravel.pkjs

import android.content.Context
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.uuid.Uuid

/** [WatchappIds] as HMAC-SHA256 under the app's [secret]. */
class HmacWatchappIds(private val secret: (Uuid) -> ByteArray) : WatchappIds {
    override fun watchId(app: Uuid, serial: String): String = derive("watch", app, serial)

    override fun accountId(app: Uuid): String = derive("account", app, null)

    override fun timelineId(app: Uuid): String = derive("timeline", app, null)

    // The kind leads and ends at a 0 byte, so no two kinds sign the same bytes.
    private fun derive(kind: String, app: Uuid, serial: String?): String {
        val mac = Mac.getInstance(MAC_ALGORITHM).apply { init(SecretKeySpec(secret(app), MAC_ALGORITHM)) }
        mac.update(kind.encodeToByteArray())
        mac.update(0)
        mac.update(app.toString().encodeToByteArray())
        if (serial != null) {
            mac.update(0)
            mac.update(serial.encodeToByteArray())
        }
        // 32 hex characters, the length of the MD5 tokens these replace.
        return mac.doFinal().take(ID_BYTES).joinToString("") { byte ->
            (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
    }
}

/**
 * This install's [WatchappIds]. Their secrets are backed up with the app's files, as watchapps' saved data is, so a
 * phone restored from a backup gives each app the IDs that data holds.
 */
fun installWatchappIds(context: Context): WatchappIds = installWatchappIds(context.filesDir)

internal fun installWatchappIds(filesDir: File): WatchappIds {
    val shared = WatchappIdSecret(File(filesDir, WATCHAPP_ID_SECRET_FILE))
    val resetApps = ResetAppSecrets(filesDir)
    fun secretOf(app: Uuid) = resetApps.secretOf(app) ?: shared
    return object : WatchappIds by HmacWatchappIds({ secretOf(it).bytes() }) {
        override fun lasting(app: Uuid): Boolean = secretOf(app).isStored()

        override fun renew(app: Uuid): Boolean = resetApps.renew(app)
    }
}

/**
 * The secrets of apps that were reset, one file per app in [dir]. A file outlives the app, because without it the app
 * has the IDs from before the reset again.
 */
private class ResetAppSecrets(private val dir: File) {
    private val opened = ConcurrentHashMap<Uuid, WatchappIdSecret>()

    private fun fileOf(app: Uuid) = File(dir, "$WATCHAPP_ID_SECRET_FILE-$app")

    fun secretOf(app: Uuid): WatchappIdSecret? = opened[app]
        ?: fileOf(app).takeIf(File::exists)?.let { file -> opened.getOrPut(app) { WatchappIdSecret(file) } }

    fun renew(app: Uuid): Boolean {
        val secret = secretOf(app) ?: WatchappIdSecret(fileOf(app))
        val stored = secret.renew()
        // Without a sure save the next use goes by the file, as a later process does.
        if (stored) opened[app] = secret else opened.remove(app)
        return stored
    }
}

internal const val WATCHAPP_ID_SECRET_FILE = "watchapp_id_secret"

private const val MAC_ALGORITHM = "HmacSHA256"
private const val ID_BYTES = 16
