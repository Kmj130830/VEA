package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class G2paJapaneseNasalTailUpdatePlannerTest {
    @Test
    fun mapsZeroVsmContextByteToContextualMode() {
        assertEquals(
            G2paJapaneseNasalTailMode.CONTEXTUAL_NEXT_NOTE,
            G2paJapaneseNasalTailMode.fromVsmContextMode(0)
        )
    }

    @Test
    fun mapsAnyNonzeroVsmContextByteToFixedMode() {
        assertEquals(
            G2paJapaneseNasalTailMode.FIXED_NASAL,
            G2paJapaneseNasalTailMode.fromVsmContextMode(1)
        )
        assertEquals(
            G2paJapaneseNasalTailMode.FIXED_NASAL,
            G2paJapaneseNasalTailMode.fromVsmContextMode(0xFF)
        )
    }

    @Test
    fun rejectsValuesOutsideAnUnsignedByte() {
        assertTrue(runCatching {
            G2paJapaneseNasalTailMode.fromVsmContextMode(-1)
        }.isFailure)
        assertTrue(runCatching {
            G2paJapaneseNasalTailMode.fromVsmContextMode(0x100)
        }.isFailure)
    }

    @Test
    fun rejectsLanguageIdsOutsideTheNativeSevenBitRange() {
        val notes = listOf(note("ん", phonemes = "", valid = false))
        val range = G2paJapaneseNasalTailRange(0, 1)

        assertTrue(runCatching {
            G2paJapaneseNasalTailUpdatePlanner.plan(
                cursorNotes = notes,
                range = range,
                managerLanguageId = -1,
                mode = G2paJapaneseNasalTailMode.FIXED_NASAL
            )
        }.isFailure)
        assertTrue(runCatching {
            G2paJapaneseNasalTailUpdatePlanner.plan(
                cursorNotes = notes,
                range = range,
                managerLanguageId = 0x80,
                mode = G2paJapaneseNasalTailMode.FIXED_NASAL
            )
        }.isFailure)
    }

    @Test
    fun contextualModeUsesTheFollowingNoteLyric() {
        val plan = planner(
            notes = listOf(
                note("ん", phonemes = "", valid = false),
                note("き", languageId = 7)
            ),
            start = 0,
            consumed = 1,
            mode = G2paJapaneseNasalTailMode.CONTEXTUAL_NEXT_NOTE
        )

        assertEquals(
            listOf(G2paJapaneseNasalTailUpdate(
                cursorIndex = 0,
                phonemes = "N'",
                phonemesValid = true,
                languageId = 7,
                nativeOptionFlags = 0x0F,
                nativeMode = 0x26
            )),
            plan.updates
        )
    }

    @Test
    fun fixedModeAlwaysPlansTheRecoveredNasalPhoneme() {
        val plan = planner(
            notes = listOf(
                note("ン", phonemes = "old", valid = true),
                note("み", languageId = 7)
            ),
            start = 0,
            consumed = 1,
            mode = G2paJapaneseNasalTailMode.FIXED_NASAL
        )

        assertEquals("N\\", plan.updates.single().phonemes)
    }

    @Test
    fun skipsNotesThatAreNotJapaneseNasalAliases() {
        val plan = planner(
            notes = listOf(note("んん", phonemes = "", valid = false)),
            start = 0,
            consumed = 1,
            mode = G2paJapaneseNasalTailMode.FIXED_NASAL
        )

        assertTrue(plan.updates.isEmpty())
    }

    @Test
    fun rewritesMatchingPhonemesWhenTheCurrentLanguageIdDiffers() {
        val plan = planner(
            notes = listOf(
                note("ん", phonemes = "N\\", valid = true, languageId = 2)
            ),
            start = 0,
            consumed = 1,
            mode = G2paJapaneseNasalTailMode.FIXED_NASAL
        )

        assertEquals(
            G2paJapaneseNasalTailUpdate(
                cursorIndex = 0,
                phonemes = "N\\",
                phonemesValid = true,
                languageId = 7,
                nativeOptionFlags = 0x0F,
                nativeMode = 0x26
            ),
            plan.updates.single()
        )
    }

    @Test
    fun skipsBlockedNotesAndValidNotesAlreadyHoldingTheTarget() {
        val plan = planner(
            notes = listOf(
                note("ん", phonemes = "N\\", valid = true),
                note("nn", phonemes = "", valid = false, blocked = true)
            ),
            start = 0,
            consumed = 2,
            mode = G2paJapaneseNasalTailMode.FIXED_NASAL
        )

        assertTrue(plan.updates.isEmpty())
    }

    @Test
    fun rewritesMatchingTextWhenTheExistingPhonemesAreInvalid() {
        val plan = planner(
            notes = listOf(note("m", phonemes = "N\\", valid = false)),
            start = 0,
            consumed = 1,
            mode = G2paJapaneseNasalTailMode.FIXED_NASAL
        )

        assertEquals("N\\", plan.updates.single().phonemes)
    }

    @Test
    fun respectsTheExclusiveEndButCanReadTheEndNoteAsContext() {
        val notes = listOf(
            note("ん", phonemes = "", valid = false),
            note("か", phonemes = "", valid = false)
        )
        val plan = planner(
            notes = notes,
            start = 0,
            consumed = 1,
            mode = G2paJapaneseNasalTailMode.CONTEXTUAL_NEXT_NOTE
        )

        assertEquals(listOf(0), plan.range.cursorIndices.toList())
        assertEquals(
            listOf(G2paJapaneseNasalTailUpdate(
                0,
                "N",
                phonemesValid = true,
                languageId = 7,
                nativeOptionFlags = 0x0F,
                nativeMode = 0x26
            )),
            plan.updates
        )
    }

    private fun planner(
        notes: List<G2paNoteSnapshot>,
        start: Int,
        consumed: Int,
        mode: G2paJapaneseNasalTailMode
    ) = G2paJapaneseNasalTailUpdatePlanner.plan(
        cursorNotes = notes,
        range = G2paJapaneseNasalTailRangePlanner.plan(
            cursorNoteCount = notes.size,
            startCursorIndex = start,
            consumedNoteCount = consumed
        ),
        managerLanguageId = 7,
        mode = mode
    )

    private fun note(
        lyric: String,
        phonemes: String = "",
        valid: Boolean = true,
        languageId: Int = 7,
        blocked: Boolean = false
    ) = G2paNoteSnapshot(
        lyric = lyric,
        phonemes = phonemes,
        phonemeWriteBlocked = blocked,
        phonemesValid = valid,
        languageId = languageId
    )
}
