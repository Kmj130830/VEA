package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class G2paJapaneseNasalTailRangePlannerTest {
    @Test
    fun startsAtTheInputCursorWhenItHasNoPreviousNote() {
        val range = G2paJapaneseNasalTailRangePlanner.plan(
            cursorNoteCount = 4,
            startCursorIndex = 0,
            consumedNoteCount = 2
        )

        assertEquals(0, range.startInclusive)
        assertEquals(2, range.endExclusive)
        assertEquals(listOf(0, 1), range.cursorIndices.toList())
        assertFalse(range.isEmpty)
    }

    @Test
    fun includesThePreviousSameKeyNoteBeforeTheInputCursor() {
        val range = G2paJapaneseNasalTailRangePlanner.plan(
            cursorNoteCount = 5,
            startCursorIndex = 2,
            consumedNoteCount = 2
        )

        assertEquals(1, range.startInclusive)
        assertEquals(4, range.endExclusive)
        assertEquals(listOf(1, 2, 3), range.cursorIndices.toList())
    }

    @Test
    fun includesOnlyThePreviousNoteWhenNoSegmentWasConsumed() {
        val range = G2paJapaneseNasalTailRangePlanner.plan(
            cursorNoteCount = 5,
            startCursorIndex = 3,
            consumedNoteCount = 0
        )

        assertEquals(listOf(2), range.cursorIndices.toList())
    }

    @Test
    fun endsAtTheNullCursorWhenSegmentConsumptionReachesChainEnd() {
        val range = G2paJapaneseNasalTailRangePlanner.plan(
            cursorNoteCount = 3,
            startCursorIndex = 1,
            consumedNoteCount = 2
        )

        assertEquals(3, range.endExclusive)
        assertEquals(listOf(0, 1, 2), range.cursorIndices.toList())
    }

    @Test
    fun representsAnEndCursorAsAnEmptyRange() {
        val range = G2paJapaneseNasalTailRangePlanner.plan(
            cursorNoteCount = 3,
            startCursorIndex = 3,
            consumedNoteCount = 0
        )

        assertTrue(range.isEmpty)
        assertTrue(range.cursorIndices.isEmpty())
        assertEquals(3, range.startInclusive)
        assertEquals(3, range.endExclusive)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsConsumptionPastTheCursorChain() {
        G2paJapaneseNasalTailRangePlanner.plan(
            cursorNoteCount = 2,
            startCursorIndex = 1,
            consumedNoteCount = 2
        )
    }
}
