package io.rebble.libpebblecommon.js

import com.anopticlabs.gravel.pkjs.WatchappIds
import io.ktor.utils.io.core.toByteArray
import io.rebble.libpebblecommon.WatchConfigFlow
import io.rebble.libpebblecommon.connection.PKJSToken
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import io.rebble.libpebblecommon.locker.WatchappPermissions
import io.rebble.libpebblecommon.services.WatchInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.Buffer
import kotlin.uuid.Uuid

/**
 * Watchapp tokens are the app's [WatchappIds], but the watch token is upstream's while the app's
 * [LockerAppPermissionType.PermanentWatchId] is on (DESIGN_NOTES, "Watchapp IDs").
 */
class JsTokenUtil(
    private val watchConfigFlow: WatchConfigFlow,
    private val watchappIds: WatchappIds,
    private val watchappPermissions: WatchappPermissions,
): PKJSToken {
    companion object {
        private const val ACCOUNT_TOKEN_SALT =
            "MMIxeUT[G9/U#(7V67O^EuADSw,{\$C;B}`>|-nlrQCs|t|k=P_!*LETm,RKc,BG*'"
    }

    private fun md5Digest(input: String): String {
        val data = Buffer()
        data.write(input.toByteArray())
        return data.md5().hex().lowercase()
    }

    private suspend fun generateToken(uuid: Uuid, developerId: String?, seed: String): String {
        val unhashed = buildString {
            append(seed)
            append(developerId ?: uuid.toString().uppercase())
            append(ACCOUNT_TOKEN_SALT)
        }
        return md5Digest(unhashed)
    }

    suspend fun getWatchToken(uuid: Uuid, developerId: String?, watchInfo: WatchInfo): String {
        val serial = watchInfo.serial
        if (watchappPermissions.isWatchappPermissionGranted(uuid, LockerAppPermissionType.PermanentWatchId)) {
            return generateToken(uuid, developerId, serial)
        }
        return withContext(Dispatchers.IO) { watchappIds.watchId(uuid, serial) }
    }

    override suspend fun getAccountToken(appUuid: Uuid): String =
        withContext(Dispatchers.IO) { watchappIds.accountId(appUuid) }

    suspend fun getTimelineToken(uuid: Uuid): String? =
        if (watchConfigFlow.value.emulateRemoteTimeline) {
            withContext(Dispatchers.IO) { watchappIds.timelineId(uuid) }
        } else {
            null
        }

    suspend fun getSandboxTimelineToken(uuid: Uuid): String? {
        //TODO: Get sandbox timeline token from API
        //RWS.timelineClientFlow.filterNotNull().first().getSandboxUserToken(uuid.toString())
        return null
    }
}