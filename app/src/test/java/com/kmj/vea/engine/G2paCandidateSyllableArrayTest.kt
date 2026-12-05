package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class G2paCandidateSyllableArrayTest {
    @Test
    fun preservesCandidateOrderAndPerCandidateLanguageIds() {
        val result = G2paCandidateSyllableArray(
            candidates = listOf(
                G2paSyllableSegCandidate(
                    languageId = 0x4a50,
                    syllableSegArray = G2paSyllableSegArray(
                        listOf(G2paSyllableSegment("きゃ", "ky a"))
                    )
                ),
                G2paSyllableSegCandidate(
                    languageId = 0x4a50,
                    syllableSegArray = G2paSyllableSegArray(
                        listOf(
                            G2paSyllableSegment("き", "k i"),
                            G2paSyllableSegment("ゃ", "y a")
                        )
                    )
                ),
                G2paSyllableSegCandidate(
                    languageId = 0x4b4f,
                    syllableSegArray = G2paSyllableSegArray(emptyList())
                )
            )
        )

        assertEquals(3, result.size)
        assertEquals(0x4a50, result[0].languageId)
        assertEquals(1, result.syllableSegArray(0).size)
        assertEquals("きゃ", result.syllableSegArray(0)[0].syllable)
        assertEquals(2, result[1].syllableSegArray.size)
        assertEquals("ゃ", result[1].syllableSegArray[1].syllable)
        assertEquals(0x4b4f, result[2].languageId)
        assertEquals(0, result[2].syllableSegArray.size)
    }

    @Test
    fun allowsAnEmptyCandidateCollection() {
        val result = G2paCandidateSyllableArray(emptyList())

        assertEquals(0, result.size)
    }
}
