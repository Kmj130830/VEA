package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class G2paSyllableSegmentTest {
    @Test
    fun preservesSyllableAndPhonemeStringsWithoutTokenizingOrTrimming() {
        val original = G2paSyllableSegArray(
            listOf(
                G2paSyllableSegment(
                    syllable = "こんにちは",
                    phonemes = "k o N n i ch i w a"
                ),
                G2paSyllableSegment(
                    syllable = " ",
                    phonemes = ""
                ),
                G2paSyllableSegment(
                    syllable = "가",
                    phonemes = "k a "
                )
            )
        )

        assertEquals(3, original.size)
        assertEquals("こんにちは", original[0].syllable)
        assertEquals("k o N n i ch i w a", original[0].phonemes)
        assertEquals(" ", original[1].syllable)
        assertEquals("", original[1].phonemes)
        assertEquals("k a ", original[2].phonemes)
    }


    @Test
    fun preservesNestedArrayOrderAndEmptyInnerArrays() {
        val result = G2paSyllableSegArrayArray(
            arrays = listOf(
                G2paSyllableSegArray(
                    listOf(
                        G2paSyllableSegment("きゃ", "ky a"),
                        G2paSyllableSegment("ん", "N")
                    )
                ),
                G2paSyllableSegArray(emptyList()),
                G2paSyllableSegArray(
                    listOf(
                        G2paSyllableSegment("ガ", "g a")
                    )
                )
            )
        )

        assertEquals(3, result.size)
        assertEquals(2, result[0].size)
        assertEquals("きゃ", result[0][0].syllable)
        assertEquals("ky a", result[0][0].phonemes)
        assertEquals(0, result[1].size)
        assertEquals("ガ", result[2][0].syllable)
        assertEquals("g a", result[2][0].phonemes)
    }

    @Test
    fun selectsCandidateByExplicitIndexAndPreservesLanguageTag() {
        val candidates = G2paCandidateSyllableArray(
            listOf(
                G2paSyllableSegCandidate(
                    languageId = 2,
                    syllableSegArray = G2paSyllableSegArray(
                        listOf(G2paSyllableSegment("가", "k a"))
                    )
                ),
                G2paSyllableSegCandidate(
                    languageId = 7,
                    syllableSegArray = G2paSyllableSegArray(
                        listOf(G2paSyllableSegment("ん", "N"))
                    )
                )
            )
        )

        val selected = candidates.select(1)

        assertEquals(1, selected.candidateIndex)
        assertEquals(7, selected.languageId)
        assertEquals("ん", selected.syllableSegArray.single().syllable)
        assertEquals("N", selected.syllableSegArray.single().phonemes)
    }

    @Test
    fun rejectsCandidateIndexOutsideTheRecoveredCollection() {
        val candidates = G2paCandidateSyllableArray(
            listOf(
                G2paSyllableSegCandidate(
                    languageId = 7,
                    syllableSegArray = G2paSyllableSegArray(emptyList())
                )
            )
        )
        assertThrows(IndexOutOfBoundsException::class.java) {
            candidates.select(1)
        }
    }

    @Test
    fun allowsEmptyResultAndKeepsIndexingConsistent() {
        val empty = G2paSyllableSegArray(emptyList())

        assertEquals(0, empty.size)
    }
}
