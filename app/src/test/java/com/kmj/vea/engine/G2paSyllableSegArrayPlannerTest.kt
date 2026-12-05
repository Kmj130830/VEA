package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class G2paSyllableSegArrayPlannerTest {
    @Test
    fun mapsEachInnerSegmentToTheFollowingNoteInOrder() {
        val notes = listOf(
            note("n0", "old0", "old", valid = true, language = 1),
            note("n1", "old1", "old", valid = true, language = 1),
            note("n2", "old2", "old", valid = true, language = 1),
            note("n3", "old3", "old", valid = true, language = 1)
        )
        val selected = segments(
            G2paSyllableSegment("きゃ", "ky a"),
            G2paSyllableSegment("ん", "N")
        )

        val plan = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            notes = notes,
            startNoteIndex = 1,
            managerLanguageId = 1
        )

        assertEquals(listOf(1, 2), plan.updates.map { it.noteIndex })
        assertEquals(listOf("きゃ", "ん"), plan.updates.map { it.syllable })
        assertEquals(1, plan.cursorAdvance.startNoteIndex)
        assertEquals(2, plan.cursorAdvance.consumedNoteCount)
        assertEquals(3, plan.cursorAdvance.nextNoteIndex)
    }

    @Test
    fun skipsPhonemeSetterWhenTextIsValidAndLanguageMatches() {
        val selected = segments(G2paSyllableSegment("か", "k a"))
        val notes = listOf(note("n0", "か", "k a", valid = true, language = 7))

        val update = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            notes = notes,
            startNoteIndex = 0,
            managerLanguageId = 7
        ).updates.single()

        assertFalse(update.setLyric)
        assertFalse(update.setPhonemes)
    }

    @Test
    fun phonemeSetterRunsWhenTextDiffersEvenWhenExistingTextIsValid() {
        val selected = segments(G2paSyllableSegment("か", "k aː"))
        val notes = listOf(note("n0", "か", "k a", valid = true, language = 7))

        val update = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            notes = notes,
            startNoteIndex = 0,
            managerLanguageId = 7
        ).updates.single()

        assertFalse(update.setLyric)
        assertTrue(update.setPhonemes)
    }

    @Test
    fun phonemeSetterRunsWhenTextMatchesButPhonemesAreInvalid() {
        val selected = segments(G2paSyllableSegment("か", "k a"))
        val notes = listOf(note("n0", "か", "k a", valid = false, language = 7))

        val update = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            notes = notes,
            startNoteIndex = 0,
            managerLanguageId = 7
        ).updates.single()

        assertTrue(update.setPhonemes)
    }

    @Test
    fun phonemeSetterRunsWhenTextMatchesButLanguageDoesNot() {
        val selected = segments(G2paSyllableSegment("か", "k a"))
        val notes = listOf(note("n0", "か", "k a", valid = true, language = 3))

        val update = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            notes = notes,
            startNoteIndex = 0,
            managerLanguageId = 7
        ).updates.single()

        assertTrue(update.setPhonemes)
    }

    @Test
    fun blockedNoteStillAcceptsChangedLyricButSkipsPhonemeWrite() {
        val selected = segments(G2paSyllableSegment("きゃ", "ky a"))
        val notes = listOf(
            note("n0", "き", "k i", valid = false, language = 1, blocked = true)
        )

        val update = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            notes = notes,
            startNoteIndex = 0,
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
        val notes = listOf(
            note("n0", "か", "k a", valid = true, language = 2),
            note("n1", "き", "k i", valid = true, language = 2)
        )

        val plan = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = selected,
            notes = notes,
            startNoteIndex = 0,
            managerLanguageId = 2
        )

        assertTrue(plan.updates.all { !it.setLyric && !it.setPhonemes })
        assertEquals(2, plan.cursorAdvance.consumedNoteCount)
        assertEquals(2, plan.cursorAdvance.nextNoteIndex)
    }

    @Test
    fun emptyInnerArrayLeavesCursorUnchanged() {
        val plan = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = G2paSyllableSegArray(emptyList()),
            notes = listOf(note("n0", "か", "k a", valid = true, language = 2)),
            startNoteIndex = 1,
            managerLanguageId = 2
        )

        assertTrue(plan.updates.isEmpty())
        assertEquals(1, plan.cursorAdvance.nextNoteIndex)
        assertEquals(0, plan.cursorAdvance.consumedNoteCount)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsArrayThatWouldAdvancePastAvailableNotes() {
        G2paSyllableSegArrayPlanner.plan(
            selectedSegments = segments(
                G2paSyllableSegment("か", "k a"),
                G2paSyllableSegment("き", "k i")
            ),
            notes = listOf(note("n0", "か", "k a", valid = true, language = 2)),
            startNoteIndex = 0,
            managerLanguageId = 2
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsStartBeyondTheEndCursor() {
        G2paSyllableSegArrayPlanner.plan(
            selectedSegments = G2paSyllableSegArray(emptyList()),
            notes = emptyList(),
            startNoteIndex = 1,
            managerLanguageId = 2
        )
    }

    private fun segments(vararg values: G2paSyllableSegment) =
        G2paSyllableSegArray(values.toList())

    private fun note(
        ignoredId: String,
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
