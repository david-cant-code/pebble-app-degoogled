package com.anopticlabs.gravel.pkjs

import android.content.Context
import java.io.File
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.uuid.Uuid

/** [WatchappIds] as HMAC-SHA256 under [secret]. */
class HmacWatchappIds(private val secret: () -> ByteArray) : WatchappIds {
    override fun watchId(app: Uuid, serial: String): String = derive("watch", app, serial)

    override fun accountId(app: Uuid): String = derive("account", app, null)

    override fun timelineId(app: Uuid): String = derive("timeline", app, null)

    // The kind leads and ends at a 0 byte, so no two kinds sign the same bytes.
    private fun derive(kind: String, app: Uuid, serial: String?): String {
        val mac = Mac.getInstance(MAC_ALGORITHM).apply { init(SecretKeySpec(secret(), MAC_ALGORITHM)) }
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
 * This install's [WatchappIds]. Their secret is backed up with the app's files, as watchapps' saved data is, so a phone
 * restored from a backup gives each app the IDs that data holds.
 */
fun installWatchappIds(context: Context): WatchappIds {
    val secret = WatchappIdSecret(File(context.filesDir, WATCHAPP_ID_SECRET_FILE))
    return object : WatchappIds by HmacWatchappIds(secret::bytes) {
        override val lasting: Boolean get() = secret.isStored()
    }
}

internal const val WATCHAPP_ID_SECRET_FILE = "watchapp_id_secret"

private const val MAC_ALGORITHM = "HmacSHA256"
private const val ID_BYTES = 16
