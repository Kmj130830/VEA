package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class G2paJapaneseNasalContextResolverTest {
    @Test
    fun matchesAllFiveJapaneseNasalCarrierAliases() {
        assertEquals(true, G2paJapaneseNasalContextResolver.isNasalCarrierLyric("ん"))
        assertEquals(true, G2paJapaneseNasalContextResolver.isNasalCarrierLyric("ン"))
        assertEquals(true, G2paJapaneseNasalContextResolver.isNasalCarrierLyric("nn"))
        assertEquals(true, G2paJapaneseNasalContextResolver.isNasalCarrierLyric("n"))
        assertEquals(true, G2paJapaneseNasalContextResolver.isNasalCarrierLyric("m"))
    }

    @Test
    fun normalizesRomanizedAliasesAndRejectsNonAliases() {
        assertEquals(true, G2paJapaneseNasalContextResolver.isNasalCarrierLyric("NN"))
        assertEquals(true, G2paJapaneseNasalContextResolver.isNasalCarrierLyric("M"))
        assertEquals(false, G2paJapaneseNasalContextResolver.isNasalCarrierLyric("んん"))
        assertEquals(false, G2paJapaneseNasalContextResolver.isNasalCarrierLyric("na"))
        assertEquals(false, G2paJapaneseNasalContextResolver.isNasalCarrierLyric("た"))
    }

    @Test
    fun resolvesTheSixRecoveredJapaneseContextGroups() {
        assertEquals("N\\", G2paJapaneseNasalContextResolver.resolve("あ"))
        assertEquals("N'", G2paJapaneseNasalContextResolver.resolve("gye"))
        assertEquals("N", G2paJapaneseNasalContextResolver.resolve("ご"))
        assertEquals("m'", G2paJapaneseNasalContextResolver.resolve("pye"))
        assertEquals("m", G2paJapaneseNasalContextResolver.resolve("ぽ"))
        assertEquals("J", G2paJapaneseNasalContextResolver.resolve("nyu"))
    }

    @Test
    fun filtersNextNoteLyricsByManagerLanguageLikeTheNativeTailHelper() {
        assertEquals(
            "N'",
            G2paJapaneseNasalContextResolver.resolveNextNote(
                note(lyric = "ぎ", languageId = 7),
                managerLanguageId = 7
            )
        )
        assertEquals(
            "n",
            G2paJapaneseNasalContextResolver.resolveNextNote(
                note(lyric = "あ", languageId = 2),
                managerLanguageId = 7
            )
        )
        assertEquals(
            "N\\",
            G2paJapaneseNasalContextResolver.resolveNextNote(
                note(lyric = "-", languageId = 2),
                managerLanguageId = 7
            )
        )
        assertEquals(
            "n",
            G2paJapaneseNasalContextResolver.resolveNextNote(
                nextNote = null,
                managerLanguageId = 7
            )
        )
    }

    @Test
    fun lowercasesRomanizedContextBeforeLookup() {
        assertEquals("N'", G2paJapaneseNasalContextResolver.resolve("KYA"))
        assertEquals("m", G2paJapaneseNasalContextResolver.resolve("PO"))
    }

    @Test
    fun usesTheNativeFallbackForMissingOrUnmatchedContext() {
        assertEquals("n", G2paJapaneseNasalContextResolver.resolve(null))
        assertEquals("n", G2paJapaneseNasalContextResolver.resolve(""))
        assertEquals("n", G2paJapaneseNasalContextResolver.resolve("た"))
    }

    @Test
    fun recognizesTheThreeRecoveredSeparatorAndLongVowelKeys() {
        assertEquals("N\\", G2paJapaneseNasalContextResolver.resolve("ー"))
        assertEquals("N\\", G2paJapaneseNasalContextResolver.resolve("−"))
        assertEquals("N\\", G2paJapaneseNasalContextResolver.resolve("-"))
    }
    private fun note(lyric: String, languageId: Int) = G2paNoteSnapshot(
        lyric = lyric,
        phonemes = "",
        phonemeWriteBlocked = false,
        phonemesValid = false,
        languageId = languageId
    )
}
