package com.kmj.vea.engine

import org.junit.Assert.assertEquals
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
    fun allowsEmptyResultAndKeepsIndexingConsistent() {
        val empty = G2paSyllableSegArray(emptyList())

        assertEquals(0, empty.size)
    }
}
