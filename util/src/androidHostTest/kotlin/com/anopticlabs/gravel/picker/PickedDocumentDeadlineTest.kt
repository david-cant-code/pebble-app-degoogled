package com.anopticlabs.gravel.picker

import PICKED_DOCUMENT_DEADLINE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class PickedDocumentDeadlineTest {
    @Test
    fun pickedDocumentsHaveSixtySecondsToOpen() {
        assertEquals(60.seconds, PICKED_DOCUMENT_DEADLINE)
    }
}
