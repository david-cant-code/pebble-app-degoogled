package io.rebble.libpebblecommon.js

import com.anopticlabs.gravel.pkjs.WatchappIds
import io.rebble.libpebblecommon.WatchConfigFlow
import io.rebble.libpebblecommon.connection.PKJSToken
import io.rebble.libpebblecommon.services.WatchInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlin.uuid.Uuid

/** Watchapp tokens are the app's [WatchappIds] (DESIGN_NOTES, "Watchapp IDs"). */
class JsTokenUtil(
    private val watchConfigFlow: WatchConfigFlow,
    private val watchappIds: WatchappIds,
): PKJSToken {
    suspend fun getWatchToken(uuid: Uuid, watchInfo: WatchInfo): String =
        withContext(Dispatchers.IO) { watchappIds.watchId(uuid, watchInfo.serial) }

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