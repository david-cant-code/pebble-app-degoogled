package com.anopticlabs.gravel.pkjs

import kotlin.uuid.Uuid

/**
 * The IDs watchapp code receives as its watch, account and timeline tokens (the watch token unless the app's permanent
 * watch ID is on): each is specific to one app UUID, and the watch ID also to one watch serial.
 */
interface WatchappIds {
    fun watchId(app: Uuid, serial: String): String

    fun accountId(app: Uuid): String

    fun timelineId(app: Uuid): String
}
