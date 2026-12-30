package com.anopticlabs.gravel.pkjs

import kotlin.test.Test
import kotlin.test.assertEquals

class ResetWatchappTextTest {
    private val always = resetWatchappText(permanentWatchId = false, leavesDataOnWatch = false).split("\n\n")
    private val watchId = "Permanent watch ID is on, so this app's watch ID stays the same. Turn it off if you want that to change too."
    private val onWatch = "This app may keep some of its data on your watch. A reset doesn't delete that part."

    private fun added(permanentWatchId: Boolean, leavesDataOnWatch: Boolean) =
        resetWatchappText(permanentWatchId, leavesDataOnWatch).split("\n\n") - always.toSet()

    @Test
    fun aLineIsAddedForEachThingAResetLeaves() {
        assertEquals(3, always.size)
        assertEquals(listOf(watchId), added(permanentWatchId = true, leavesDataOnWatch = false))
        assertEquals(listOf(onWatch), added(permanentWatchId = false, leavesDataOnWatch = true))
        assertEquals(listOf(watchId, onWatch), added(permanentWatchId = true, leavesDataOnWatch = true))
    }
}
