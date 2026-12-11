package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class G2paJapaneseNoteWriteResultTest {
    @Test
    fun treatsZeroAsSuccessfulForBothSetterFields() {
        val lyric = result(G2paJapaneseNoteWriteField.LYRIC, 0)
        val phonemes = result(G2paJapaneseNoteWriteField.PHONEMES, 0)

        assertTrue(lyric.succeeded)
        assertNull(lyric.knownPhonemeFailure)
        assertTrue(phonemes.succeeded)
        assertNull(phonemes.knownPhonemeFailure)
    }

    @Test
    fun decodesKnownPhonemeSetterFailures() {
        assertEquals(
            G2paJapanesePhonemeWriteFailure.NOTE_WRITE_BLOCKED,
            result(G2paJapaneseNoteWriteField.PHONEMES, 9).knownPhonemeFailure
        )
        assertEquals(
            G2paJapanesePhonemeWriteFailure.NULL_PHONEME_STRING,
            result(G2paJapaneseNoteWriteField.PHONEMES, 2).knownPhonemeFailure
        )
        assertEquals(
            G2paJapanesePhonemeWriteFailure.EMPTY_NORMALIZED_PHONEMES,
            result(G2paJapaneseNoteWriteField.PHONEMES, 0x36).knownPhonemeFailure
        )
    }

    @Test
    fun preservesUnknownErrorsWithoutInventingTheirMeaning() {
        val result = result(G2paJapaneseNoteWriteField.PHONEMES, 0x52)

        assertFalse(result.succeeded)
        assertNull(result.knownPhonemeFailure)
        assertEquals(0x52, result.nativeReturnCode)
    }

    @Test
    fun doesNotApplyPhonemeSpecificErrorNamesToLyricWrites() {
        val result = result(G2paJapaneseNoteWriteField.LYRIC, 9)

        assertFalse(result.succeeded)
        assertNull(result.knownPhonemeFailure)
        assertEquals(9, result.nativeReturnCode)
    }

    private fun result(
        field: G2paJapaneseNoteWriteField,
        code: Int
    ) = G2paJapaneseNoteWriteResult(
        noteId = "note-1",
        stage = G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
        writeField = field,
        nativeReturnCode = code
    )
}
