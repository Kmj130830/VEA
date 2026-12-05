package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class G2paNoteSnapshotTest {
    @Test
    fun preservesPerNoteTextValidityAndLanguageIdExactly() {
        val snapshot = G2paNoteSnapshot(
            lyric = "きゃ ん",
            phonemes = "ky a N",
            phonemeWriteBlocked = false,
            phonemesValid = true,
            languageId = 0x4a50
        )

        assertEquals("きゃ ん", snapshot.lyric)
        assertEquals("ky a N", snapshot.phonemes)
        assertEquals(false, snapshot.phonemeWriteBlocked)
        assertEquals(true, snapshot.phonemesValid)
        assertEquals(0x4a50, snapshot.languageId)
    }

    @Test
    fun preservesEmptyAndInvalidNoteStateWithoutInventingPhones() {
        val snapshot = G2paNoteSnapshot(
            lyric = "",
            phonemes = "",
            phonemeWriteBlocked = true,
            phonemesValid = false,
            languageId = 0
        )

        assertEquals("", snapshot.lyric)
        assertEquals("", snapshot.phonemes)
        assertEquals(true, snapshot.phonemeWriteBlocked)
        assertEquals(false, snapshot.phonemesValid)
        assertEquals(0, snapshot.languageId)
    }

    @Test
    fun dataClassCopyKeepsOtherNoteFieldsIndependent() {
        val source = G2paNoteSnapshot(
            lyric = "가",
            phonemes = "k a",
            phonemeWriteBlocked = false,
            phonemesValid = true,
            languageId = 1
        )

        val updated = source.copy(phonemes = "k aː")

        assertEquals("가", updated.lyric)
        assertEquals("k aː", updated.phonemes)
        assertEquals(false, updated.phonemeWriteBlocked)
        assertEquals(true, updated.phonemesValid)
        assertEquals(1, updated.languageId)
        assertEquals("k a", source.phonemes)
    }
}
