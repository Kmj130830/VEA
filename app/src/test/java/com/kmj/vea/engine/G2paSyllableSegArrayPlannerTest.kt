package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class G2paSyllableSegArrayPlannerTest {
    @Test
    fun mapsEachInnerSegmentToTheFollowingCursorNoteInOrder() {
        val cursorNotes = listOf(
            note("old0", "old", valid = true, language = 1),
            note("old1", "old", valid = true, language = 1),
            note("old2", "old", valid = true, language = 1),
            note("old3", "old", valid = true, language = 1)
        )
        val selected = segments(
            G2paSyllableSegment("きゃ", "ky a"),
            G2paSyllableSegment("ん", "N")
        )

        val plan = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            cursorNotes = cursorNotes,
            startCursorIndex = 1,
            managerLanguageId = 1
        )

        assertEquals(listOf(1, 2), plan.updates.map { it.cursorIndex })
        assertEquals(listOf("きゃ", "ん"), plan.updates.map { it.syllable })
        assertEquals(1, plan.cursorAdvance.startCursorIndex)
        assertEquals(2, plan.cursorAdvance.consumedNoteCount)
        assertEquals(3, plan.cursorAdvance.nextCursorIndex)
    }

    @Test
    fun skipsPhonemeSetterWhenTextIsValidAndLanguageMatches() {
        val selected = segments(G2paSyllableSegment("か", "k a"))
        val cursorNotes = listOf(note("か", "k a", valid = true, language = 7))

        val update = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            cursorNotes = cursorNotes,
            startCursorIndex = 0,
            managerLanguageId = 7
        ).updates.single()

        assertFalse(update.setLyric)
        assertFalse(update.setPhonemes)
    }

    @Test
    fun phonemeSetterRunsWhenTextDiffersEvenWhenExistingTextIsValid() {
        val selected = segments(G2paSyllableSegment("か", "k aː"))
        val cursorNotes = listOf(note("か", "k a", valid = true, language = 7))

        val update = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            cursorNotes = cursorNotes,
            startCursorIndex = 0,
            managerLanguageId = 7
        ).updates.single()

        assertFalse(update.setLyric)
        assertTrue(update.setPhonemes)
    }

    @Test
    fun phonemeSetterRunsWhenTextMatchesButPhonemesAreInvalid() {
        val selected = segments(G2paSyllableSegment("か", "k a"))
        val cursorNotes = listOf(note("か", "k a", valid = false, language = 7))

        val update = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            cursorNotes = cursorNotes,
            startCursorIndex = 0,
            managerLanguageId = 7
        ).updates.single()

        assertTrue(update.setPhonemes)
    }

    @Test
    fun phonemeSetterRunsWhenTextMatchesButLanguageDoesNot() {
        val selected = segments(G2paSyllableSegment("か", "k a"))
        val cursorNotes = listOf(note("か", "k a", valid = true, language = 3))

        val update = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            cursorNotes = cursorNotes,
            startCursorIndex = 0,
            managerLanguageId = 7
        ).updates.single()

        assertTrue(update.setPhonemes)
    }

    @Test
    fun blockedNoteStillAcceptsChangedLyricButSkipsPhonemeWrite() {
        val selected = segments(G2paSyllableSegment("きゃ", "ky a"))
        val cursorNotes = listOf(
            note("き", "k i", valid = false, language = 1, blocked = true)
        )

        val update = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            cursorNotes = cursorNotes,
            startCursorIndex = 0,
            managerLanguageId = 7
        ).updates.single()

        assertTrue(update.setLyric)
        assertFalse(update.setPhonemes)
    }

    @Test
    fun everySegmentConsumesOneNoteEvenWhenNoFieldsNeedUpdating() {
        val selected = segments(
            G2paSyllableSegment("か", "k a"),
            G2paSyllableSegment("き", "k i")
        )
        val cursorNotes = listOf(
            note("か", "k a", valid = true, language = 2),
            note("き", "k i", valid = true, language = 2)
        )

        val plan = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            cursorNotes = cursorNotes,
            startCursorIndex = 0,
            managerLanguageId = 2
        )

        assertTrue(plan.updates.all { !it.setLyric && !it.setPhonemes })
        assertEquals(2, plan.cursorAdvance.consumedNoteCount)
        assertEquals(2, plan.cursorAdvance.nextCursorIndex)
    }

    @Test
    fun emptyInnerArrayLeavesCursorUnchanged() {
        val plan = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = G2paSyllableSegArray(emptyList()),
            cursorNotes = listOf(note("か", "k a", valid = true, language = 2)),
            startCursorIndex = 1,
            managerLanguageId = 2
        )

        assertTrue(plan.updates.isEmpty())
        assertEquals(1, plan.cursorAdvance.nextCursorIndex)
        assertEquals(0, plan.cursorAdvance.consumedNoteCount)
    }

    @Test
    fun stopsAtTheEndOfTheSameKeyCursorAndReportsUnprocessedSegments() {
        val plan = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = segments(
                G2paSyllableSegment("か", "k a"),
                G2paSyllableSegment("き", "k i"),
                G2paSyllableSegment("く", "k u")
            ),
            cursorNotes = listOf(
                note("か", "k a", valid = true, language = 2),
                note("き", "k i", valid = true, language = 2)
            ),
            startCursorIndex = 1,
            managerLanguageId = 2
        )

        assertEquals(3, plan.requestedSegmentCount)
        assertEquals(listOf(1), plan.updates.map { it.cursorIndex })
        assertEquals(1, plan.cursorAdvance.consumedNoteCount)
        assertEquals(2, plan.unprocessedSegmentCount)
        assertTrue(plan.requiresLanguageManagerTailProcessing)
    }

    @Test
    fun selectedSegmentsRemainUnprocessedWhenCursorStartsAtEnd() {
        val plan = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = segments(G2paSyllableSegment("か", "k a")),
            cursorNotes = listOf(note("か", "k a", valid = true, language = 2)),
            startCursorIndex = 1,
            managerLanguageId = 2
        )

        assertTrue(plan.updates.isEmpty())
        assertEquals(1, plan.requestedSegmentCount)
        assertEquals(1, plan.unprocessedSegmentCount)
        assertEquals(0, plan.cursorAdvance.consumedNoteCount)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsStartBeyondTheEndCursor() {
        G2paSyllableSegArrayPlanner.plan(
            selectedSegments = G2paSyllableSegArray(emptyList()),
            cursorNotes = emptyList(),
            startCursorIndex = 1,
            managerLanguageId = 2
        )
    }

    private fun segments(vararg values: G2paSyllableSegment) =
        G2paSyllableSegArray(values.toList())

    private fun note(
        lyric: String,
        phonemes: String,
        valid: Boolean,
        language: Int,
        blocked: Boolean = false
    ) = G2paNoteSnapshot(
        lyric = lyric,
        phonemes = phonemes,
        phonemeWriteBlocked = blocked,
        phonemesValid = valid,
        languageId = language
    )
}
