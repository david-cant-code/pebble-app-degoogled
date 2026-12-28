package io.rebble.libpebblecommon.js

import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.entity.buildTimelineNotification
import io.rebble.libpebblecommon.packets.blobdb.TimelineItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking
import kotlin.time.Clock
import kotlin.uuid.Uuid

abstract class PKJSInterface(
    protected val jsRunner: JsRunner,
    protected val device: CompanionAppDevice,
    private val libPebble: LibPebble,
    private val jsTokenUtil: JsTokenUtil,
) {
    open fun showSimpleNotificationOnPebble(title: String, notificationText: String) {
        runBlocking {
            libPebble.sendNotification(
                buildTimelineNotification(
                    timestamp = Clock.System.now(),
                    parentId = Uuid.parse(jsRunner.appInfo.uuid),
                ) {
                    layout = TimelineItem.Layout.GenericNotification
                    attributes {
                        title { title }
                        body { notificationText }
                    }
                }
            )
        }
    }

    /**
     * Get account token: one per app (JsTokenUtil)
     */
    open fun getAccountToken(): String {
        //XXX: This is a blocking call, but it's fine because it's called from a WebView thread, maybe
        return runBlocking(Dispatchers.IO) {
            jsTokenUtil.getAccountToken(Uuid.parse(jsRunner.appInfo.uuid))
        }
    }

    // Gravel: read once, so a session's calls and its ready event agree when the app's permanent watch ID is
    // switched while it runs.
    private val sessionWatchToken by lazy {
        runBlocking(Dispatchers.IO) {
            jsTokenUtil.getWatchToken(
                uuid = Uuid.parse(jsRunner.appInfo.uuid),
                developerId = jsRunner.lockerEntry.appstoreData?.developerId,
                watchInfo = device.watchInfo
            )
        }
    }

    /**
     * Get token of the watch for storing settings (JsTokenUtil)
     */
    open fun getWatchToken(): String = sessionWatchToken

    abstract fun showToast(toast: String)

    /**
     * Open a URL e.g. configuration page
     */
    open fun openURL(url: String): String {
        runBlocking {
            jsRunner.loadUrl(url)
        }
        return url
    }
}
