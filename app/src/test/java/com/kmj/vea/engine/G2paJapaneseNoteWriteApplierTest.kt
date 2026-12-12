package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class G2paJapaneseNoteWriteApplierTest {
    @Test
    fun appliesSegmentThenTailWritesAndClearsOnlyEditedOverrides() {
        val batch = batch(
            segment = request(
                stage = G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
                lyric = "ン",
                phonemes = "N"
            ),
            tail = request(
                stage = G2paJapaneseNoteWriteRequest.Stage.NASAL_TAIL,
                phonemes = "N'"
            )
        )
        val initial = noteState(
            snapshot = G2paNoteSnapshot(
                lyric = "ん",
                phonemes = "",
                phonemeWriteBlocked = false,
                phonemesValid = false,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID
            ),
            positions = VsmNotePhonemePositionSnapshot(
                originalRawU32 = listOf(0L, 120L, 240L, 360L),
                editedOverrides = listOf(
                    VsmEditedPhonemePositionOverride(1, 140L),
                    VsmEditedPhonemePositionOverride(3, 390L)
                )
            )
        )

        val applied = G2paJapaneseNoteWriteApplier.apply(
            batch = batch,
            currentNotesById = mapOf(initial.noteId to initial)
        )
        val final = applied.updatedNotesById.getValue("note-1")

        assertEquals("ン", final.snapshot.lyric)
        assertEquals("N'", final.snapshot.phonemes)
        assertTrue(final.snapshot.phonemesValid)
        assertEquals(G2paJapaneseManagerContract.LANGUAGE_ID, final.snapshot.languageId)
        assertEquals(0, final.lastSetterResultCode)
        assertEquals(listOf(0, 0, 0), applied.writeResults.map { it.nativeReturnCode })
        assertEquals(
            listOf(
                G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
                G2paJapaneseNoteWriteRequest.Stage.NASAL_TAIL
            ),
            applied.writeResults.map { it.stage }.distinct()
        )
        assertEquals(listOf(0L, 120L, 240L, 360L), final.phonemePositions.originalRawU32)
        assertTrue(final.phonemePositions.editedOverrides.isEmpty())
        assertTrue(applied.allWritesSucceeded)
        assertFalse(applied.nativeParityVerified)
        assertTrue(applied.writeResults.all {
            it.origin == G2paJapaneseNoteWriteResultOrigin.LOCAL_STATE_APPLICATION
        })
        // Applying to the state map is immutable; the input value is untouched.
        assertEquals("", initial.snapshot.phonemes)
        assertEquals(2, initial.phonemePositions.editedOverrides.size)
    }

    @Test
    fun blockedPhonemeWriteKeepsTextMetadataAndPositionsButRecordsFailure() {
        val batch = batch(
            segment = request(
                stage = G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
                lyric = "ん",
                phonemes = "N"
            )
        )
        val initial = noteState(
            snapshot = G2paNoteSnapshot(
                lyric = "ん",
                phonemes = "old",
                phonemeWriteBlocked = true,
                phonemesValid = true,
                languageId = 2
            )
        )

        val applied = G2paJapaneseNoteWriteApplier.apply(
            batch = batch,
            currentNotesById = mapOf(initial.noteId to initial)
        )
        val final = applied.updatedNotesById.getValue(initial.noteId)

        assertEquals("ん", final.snapshot.lyric)
        assertEquals("old", final.snapshot.phonemes)
        assertTrue(final.snapshot.phonemesValid)
        assertEquals(2, final.snapshot.languageId)
        assertEquals(9, final.lastSetterResultCode)
        assertEquals(
            listOf(0, 9),
            applied.writeResults.map { it.nativeReturnCode }
        )
        assertEquals(
            G2paJapanesePhonemeWriteFailure.NOTE_WRITE_BLOCKED,
            applied.writeResults.last().knownPhonemeFailure
        )
        assertFalse(applied.allWritesSucceeded)
    }

    @Test
    fun emptyPhonemeStringReturnsKnownErrorWithoutChangingPhoneSnapshot() {
        val batch = batch(
            segment = request(
                stage = G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
                phonemes = ""
            )
        )
        val initial = noteState(
            snapshot = G2paNoteSnapshot(
                lyric = "あ",
                phonemes = "a",
                phonemeWriteBlocked = false,
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID
            )
        )

        val applied = G2paJapaneseNoteWriteApplier.apply(
            batch = batch,
            currentNotesById = mapOf(initial.noteId to initial)
        )
        val final = applied.updatedNotesById.getValue(initial.noteId)

        assertEquals("a", final.snapshot.phonemes)
        assertEquals(0x36, final.lastSetterResultCode)
        assertEquals(
            G2paJapanesePhonemeWriteFailure.EMPTY_NORMALIZED_PHONEMES,
            applied.writeResults.single().knownPhonemeFailure
        )
    }

    @Test
    fun rejectsMissingOrMismatchedNotesBeforeReturningAnApplication() {
        val batch = batch(
            segment = request(
                stage = G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
                lyric = "あ"
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            G2paJapaneseNoteWriteApplier.apply(batch, emptyMap())
        }

        val mismatched = noteState(positionTick = 961L)
        assertThrows(IllegalArgumentException::class.java) {
            G2paJapaneseNoteWriteApplier.apply(
                batch,
                mapOf(mismatched.noteId to mismatched)
            )
        }
    }

    private fun batch(
        segment: G2paJapaneseNoteWriteRequest? = null,
        tail: G2paJapaneseNoteWriteRequest? = null
    ) = G2paJapaneseNoteWriteBatch(
        partId = "part-1",
        positionTick = 960L,
        candidateIndex = 0,
        languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
        nextCursorNoteId = "next-note",
        segmentWrites = listOfNotNull(segment),
        nasalTailWrites = listOfNotNull(tail)
    )

    private fun request(
        stage: G2paJapaneseNoteWriteRequest.Stage,
        lyric: String? = null,
        phonemes: String? = null
    ) = G2paJapaneseNoteWriteRequest(
        noteId = "note-1",
        stage = stage,
        lyricWrite = lyric?.let {
            G2paJapaneseLyricWriteRequest(
                lyric = it,
                nativeOptionFlags = G2paJapaneseLyricWriteContract.NATIVE_OPTION_FLAGS
            )
        },
        phonemeWrite = phonemes?.let {
            G2paJapanesePhonemeWriteRequest(
                phonemes = it,
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
                nativeOptionFlags = 0x0F,
                nativeMode = 0x26
            )
        }
    )

    private fun noteState(
        snapshot: G2paNoteSnapshot = G2paNoteSnapshot(
            lyric = "ん",
            phonemes = "",
            phonemeWriteBlocked = false,
            phonemesValid = false,
            languageId = G2paJapaneseManagerContract.LANGUAGE_ID
        ),
        positions: VsmNotePhonemePositionSnapshot =
            VsmNotePhonemePositionSnapshot(emptyList(), emptyList()),
        positionTick: Long = 960L
    ) = G2paJapaneseOwnedNoteState(
        noteId = "note-1",
        partId = "part-1",
        positionTick = positionTick,
        snapshot = snapshot,
        phonemePositions = positions
    )
}
