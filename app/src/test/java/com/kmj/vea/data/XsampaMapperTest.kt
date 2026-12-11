package com.kmj.vea.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XsampaMapperTest {
    @Test
    fun mapsJapaneseRomaji() {
        assertEquals("ら", XsampaMapper.romanToHiragana("ra"))
        assertEquals("4 a", XsampaMapper.convert("ra", "jpn"))
        assertEquals("し", XsampaMapper.romanToHiragana("shi"))
        assertEquals("sh i", XsampaMapper.convert("shi", "jpn"))
        assertEquals("こんにちわ", XsampaMapper.romanToHiragana("konnichiwa"))
        assertEquals("がっこう", XsampaMapper.romanToHiragana("gakkou"))
    }

    @Test
    fun usesVocaloidJapanesePhoneLabelsAndTheExactNBackslashNasal() {
        assertEquals("N\\", XsampaMapper.convert("ん", "jpn"))
        assertEquals(0x005C, XsampaMapper.convert("ん", "jpn")[1].code)
        assertEquals("u", XsampaMapper.convert("う", "jpn"))
        assertEquals("sh i", XsampaMapper.convert("し", "jpn"))
        assertEquals("ch i", XsampaMapper.convert("ち", "jpn"))
        assertEquals("ts u", XsampaMapper.convert("つ", "jpn"))
        assertEquals("f u", XsampaMapper.convert("ふ", "jpn"))
        assertEquals("ky a", XsampaMapper.convert("きゃ", "jpn"))
    }

    @Test
    fun romanizedJapanesePreviewUsesVocaloidPhonesAndStopClosure() {
        assertEquals("k o N\\ ny i ch i w a", XsampaMapper.convert("konnichiwa", "jpn"))
        assertEquals("g a cl k o u", XsampaMapper.convert("gakkou", "jpn"))
    }

    @Test
    fun composesKoreanCompatibilityJamoBeforeG2p() {
        assertEquals("음", XsampaMapper.composeKoreanJamo("ㅇㅡㅁ"))
        assertEquals("M m", XsampaMapper.convert("음", "kor"))
        assertEquals("M m", XsampaMapper.convert("ㅇㅡㅁ", "kor"))
    }

    @Test
    fun keepsKoreanSyllableOnsetVowelAndCodaTogether() {
        assertEquals("k wa", XsampaMapper.convert("과", "kor"))
        assertEquals("h a n", XsampaMapper.convert("한", "kor"))
    }

    @Test
    fun mapsEnglishMeToVoicebankFriendlyDefault() {
        assertEquals("m i:", XsampaMapper.convert("me", "eng"))
        assertEquals(listOf("m i:", "m e"), XsampaMapper.pronunciationSuggestions("me", "eng"))
    }

    @Test
    fun offersMultiplePronunciationsForAmbiguousEnglishWords() {
        assertEquals(2, XsampaMapper.pronunciationSuggestions("read", "eng").size)
        assertEquals(2, XsampaMapper.pronunciationSuggestions("live", "eng").size)
        assertEquals(2, XsampaMapper.pronunciationSuggestions("wind", "eng").size)
        assertEquals(2, XsampaMapper.pronunciationSuggestions("lead", "eng").size)
        assertEquals(2, XsampaMapper.pronunciationSuggestions("use", "eng").size)
    }

    @Test
    fun combinesAlternativesAcrossAWholePhrase() {
        val choices = XsampaMapper.pronunciationSuggestions("read me", "eng")
        assertEquals(4, choices.size)
        assertTrue(choices.all { it.contains(" | ") })
    }

    @Test
    fun fallsBackToGraphemeToPhonemeRulesForOtherWords() {
        val hello = XsampaMapper.convert("hello", "eng")
        assertTrue(hello.contains("h"))
        assertTrue(hello.contains("oU"))
        assertTrue(XsampaMapper.pronunciationSuggestions("computer", "eng").isNotEmpty())
    }
}
