package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class G2paNoteCursorAdvanceTest {
    @Test
    fun advancesByTheManagerReportedConsumedNoteCount() {
        val advance = G2paNoteCursorAdvance(
            startCursorIndex = 3,
            consumedNoteCount = 2,
            cursorNoteCount = 8
        )

        assertEquals(5, advance.nextCursorIndex)
        assertEquals(3, advance.consumedCursorIndices.first)
        assertEquals(4, advance.consumedCursorIndices.last)
        assertEquals(2, advance.consumedCursorIndices.count())
    }

    @Test
    fun zeroConsumptionKeepsTheCursorAtItsStart() {
        val advance = G2paNoteCursorAdvance(
            startCursorIndex = 3,
            consumedNoteCount = 0,
            cursorNoteCount = 8
        )

        assertEquals(3, advance.nextCursorIndex)
        assertTrue(advance.consumedCursorIndices.isEmpty())
    }

    @Test
    fun fullConsumptionCanReturnTheEndCursor() {
        val advance = G2paNoteCursorAdvance(
            startCursorIndex = 2,
            consumedNoteCount = 3,
            cursorNoteCount = 5
        )

        assertEquals(5, advance.nextCursorIndex)
        assertEquals(3, advance.consumedCursorIndices.count())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeConsumedCount() {
        G2paNoteCursorAdvance(
            startCursorIndex = 0,
            consumedNoteCount = -1,
            cursorNoteCount = 5
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsAdvancingPastEndOfNoteList() {
        G2paNoteCursorAdvance(
            startCursorIndex = 4,
            consumedNoteCount = 2,
            cursorNoteCount = 5
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsStartAfterEndCursor() {
        G2paNoteCursorAdvance(
            startCursorIndex = 6,
            consumedNoteCount = 0,
            cursorNoteCount = 5
        )
    }
}
