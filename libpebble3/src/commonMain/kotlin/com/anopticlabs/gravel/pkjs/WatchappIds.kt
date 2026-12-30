package com.anopticlabs.gravel.pkjs

import kotlin.uuid.Uuid

/**
 * The IDs watchapp code receives as its watch, account and timeline tokens (the watch token unless the app's permanent
 * watch ID is on): each is specific to one app UUID, and the watch ID also to one watch serial.
 */
interface WatchappIds {
    /** False while [app]'s IDs end with this process, because their secret is not stored. */
    fun lasting(app: Uuid): Boolean = true

    /** Gives [app] new IDs. Returns false when they may not be stored; it then has its old ones or the new ones. */
    fun renew(app: Uuid): Boolean = false

    fun watchId(app: Uuid, serial: String): String

    fun accountId(app: Uuid): String

    fun timelineId(app: Uuid): String
}
