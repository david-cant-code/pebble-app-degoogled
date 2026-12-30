package io.rebble.libpebblecommon.js

import com.anopticlabs.gravel.pkjs.WatchappIds
import io.ktor.utils.io.core.toByteArray
import io.rebble.libpebblecommon.WatchConfigFlow
import io.rebble.libpebblecommon.connection.PKJSToken
import io.rebble.libpebblecommon.database.entity.LockerAppPermissionType
import io.rebble.libpebblecommon.database.entity.LockerEntry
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

        // Gravel: the timeline token every install used to hand out.
        private const val SHARED_TIMELINE_TOKEN = "emulated-dummy-token"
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

    suspend fun getWatchToken(uuid: Uuid, developerId: String?, watchInfo: WatchInfo): String =
        getWatchToken(uuid, developerId, watchInfo.serial)

    suspend fun getWatchToken(uuid: Uuid, developerId: String?, serial: String): String {
        if (watchappPermissions.isWatchappPermissionGranted(uuid, LockerAppPermissionType.PermanentWatchId)) {
            return generateToken(uuid, developerId, serial)
        }
        return withContext(Dispatchers.IO) { watchappIds.watchId(uuid, serial) }
    }

    /**
     * Gravel: the tokens [app] may have saved and does not get now, each with the one it gets, or null while the secret
     * behind [watchappIds] is not stored. [watchTokens] are those it gets, by watch serial. For each watch the order is
     * newest first: a store listing added over a sideloaded app changed upstream's token.
     */
    suspend fun replacedIds(app: LockerEntry, watchTokens: Map<String, String>): Map<String, String>? {
        if (!watchappIds.lasting(app.id)) return null
        return buildMap {
            for ((serial, current) in watchTokens) {
                put(watchappIds.watchId(app.id, serial), current)
                app.appstoreData?.let { put(generateToken(app.id, it.developerId, serial), current) }
                put(generateToken(app.id, null, serial), current)
            }
            val timelineId = watchappIds.timelineId(app.id)
            put(SHARED_TIMELINE_TOKEN, timelineId)
            app.appstoreData?.userToken?.takeIf { it.isNotBlank() }?.let { put(it, timelineId) }
        }.filter { (saved, current) -> saved != current }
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