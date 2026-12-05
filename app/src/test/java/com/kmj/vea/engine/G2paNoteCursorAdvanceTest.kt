package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class G2paNoteCursorAdvanceTest {
    @Test
    fun advancesByTheManagerReportedConsumedNoteCount() {
        val advance = G2paNoteCursorAdvance(
            startNoteIndex = 3,
            consumedNoteCount = 2,
            noteCount = 8
        )

        assertEquals(5, advance.nextNoteIndex)
        assertEquals(3, advance.consumedNoteIndices.first)
        assertEquals(4, advance.consumedNoteIndices.last)
        assertEquals(2, advance.consumedNoteIndices.count())
    }

    @Test
    fun zeroConsumptionKeepsTheCursorAtItsStart() {
        val advance = G2paNoteCursorAdvance(
            startNoteIndex = 3,
            consumedNoteCount = 0,
            noteCount = 8
        )

        assertEquals(3, advance.nextNoteIndex)
        assertTrue(advance.consumedNoteIndices.isEmpty())
    }

    @Test
    fun fullConsumptionCanReturnTheEndCursor() {
        val advance = G2paNoteCursorAdvance(
            startNoteIndex = 2,
            consumedNoteCount = 3,
            noteCount = 5
        )

        assertEquals(5, advance.nextNoteIndex)
        assertEquals(3, advance.consumedNoteIndices.count())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeConsumedCount() {
        G2paNoteCursorAdvance(
            startNoteIndex = 0,
            consumedNoteCount = -1,
            noteCount = 5
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsAdvancingPastEndOfNoteList() {
        G2paNoteCursorAdvance(
            startNoteIndex = 4,
            consumedNoteCount = 2,
            noteCount = 5
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsStartAfterEndCursor() {
        G2paNoteCursorAdvance(
            startNoteIndex = 6,
            consumedNoteCount = 0,
            noteCount = 5
        )
    }
}
