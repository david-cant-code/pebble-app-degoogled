package com.anopticlabs.gravel.pkjs

import kotlin.uuid.Uuid

/** IDs that spell out what they were derived from. */
class FakeWatchappIds(override val lasting: Boolean = true) : WatchappIds {
    override fun watchId(app: Uuid, serial: String): String = "watch:$app:$serial"

    override fun accountId(app: Uuid): String = "account:$app"

    override fun timelineId(app: Uuid): String = "timeline:$app"
}
