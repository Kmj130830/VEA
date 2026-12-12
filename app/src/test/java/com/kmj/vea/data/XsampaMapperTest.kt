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
        assertEquals("S i", XsampaMapper.convert("shi", "jpn"))
        assertEquals("こんにちわ", XsampaMapper.romanToHiragana("konnichiwa"))
        assertEquals("がっこう", XsampaMapper.romanToHiragana("gakkou"))
    }

    @Test
    fun usesOfficialVocaloidJapanesePhonemeSymbolsAndAsciiNBackslashForNasal() {
        assertEquals("N\\", XsampaMapper.convert("ん", "jpn"))
        assertEquals(0x005C, XsampaMapper.convert("ん", "jpn")[1].code)
        assertEquals("N\\", XsampaMapper.convert("m", "jpn"))
        assertEquals("N\\", XsampaMapper.convert("n", "jpn"))
        assertEquals("N\\", XsampaMapper.convert("nn", "jpn"))
        assertEquals("N\\", XsampaMapper.convert("n'", "jpn"))
        assertEquals("N\\", XsampaMapper.convert("M", "jpn"))
        assertEquals("s a N\\", XsampaMapper.convert("sam", "jpn"))
        // Table 10's standalone m/n aliases must not consume regular mora.
        assertEquals("m a", XsampaMapper.convert("ma", "jpn"))
        assertEquals("m' i", XsampaMapper.convert("mi", "jpn"))
        assertEquals("n a", XsampaMapper.convert("na", "jpn"))
        assertEquals("J i", XsampaMapper.convert("ni", "jpn"))
        assertEquals("M", XsampaMapper.convert("う", "jpn"))
        assertEquals("k' i", XsampaMapper.convert("き", "jpn"))
        assertEquals("S i", XsampaMapper.convert("し", "jpn"))
        assertEquals("tS i", XsampaMapper.convert("ち", "jpn"))
        assertEquals("ts M", XsampaMapper.convert("つ", "jpn"))
        assertEquals("p\\ M", XsampaMapper.convert("ふ", "jpn"))
        assertEquals("J i", XsampaMapper.convert("に", "jpn"))
    }

    @Test
    fun romanizedJapaneseUsesTheSameVocaloidPhoneInventory() {
        assertEquals("k o N\\ J i tS i w a", XsampaMapper.convert("konnichiwa", "jpn"))
        assertEquals("g a Sil k o M", XsampaMapper.convert("gakkou", "jpn"))
    }

    @Test
    fun mapsSpecialJapaneseMoraFromTheRecoveredG2paTables() {
        assertEquals("p\\ a", XsampaMapper.convert("ふぁ", "jpn"))
        assertEquals("ts i", XsampaMapper.convert("つぃ", "jpn"))
        assertEquals("t M", XsampaMapper.convert("とぅ", "jpn"))
        assertEquals("k' e", XsampaMapper.convert("きぇ", "jpn"))
        assertEquals("Sil", XsampaMapper.convert("っ", "jpn"))
        assertEquals("-", XsampaMapper.convert("ー", "jpn"))
        assertEquals("-", XsampaMapper.convert("−", "jpn"))
    }

    @Test
    fun romanizedSpecialMoraUsesRecoveredJapaneseG2paAliases() {
        assertEquals("p\\ a", XsampaMapper.convert("fa", "jpn"))
        assertEquals("ts a", XsampaMapper.convert("tsa", "jpn"))
        assertEquals("w i", XsampaMapper.convert("wi", "jpn"))
        assertEquals("d' i", XsampaMapper.convert("di", "jpn"))
        assertEquals("t M", XsampaMapper.convert("tu", "jpn"))
        assertEquals("j e", XsampaMapper.convert("ye", "jpn"))
        assertEquals("S e", XsampaMapper.convert("she", "jpn"))
        assertEquals("s i", XsampaMapper.convert("si", "jpn"))
        assertEquals("dz i", XsampaMapper.convert("zi", "jpn"))
        assertEquals("t' i", XsampaMapper.convert("ti", "jpn"))
        assertEquals("d' i", XsampaMapper.convert("di", "jpn"))
        assertEquals("d M", XsampaMapper.convert("du", "jpn"))
        assertEquals("p\\ e", XsampaMapper.convert("fe", "jpn"))
    }

    @Test
    fun mapsEveryRecoveredJapaneseRomanExtensionTableAlias() {
        val expected = linkedMapOf(
            "fa" to "p\\ a", "tsa" to "ts a",
            "wi" to "w i", "si" to "s i", "zi" to "dz i", "tsi" to "ts i",
            "ti" to "t' i", "di" to "d' i", "fi" to "p\\' i",
            "tu" to "t M", "du" to "d M",
            "ye" to "j e", "kye" to "k' e", "she" to "S e",
            "che" to "tS e", "tse" to "ts e", "tye" to "t' e",
            "nye" to "J e", "hye" to "C e", "mye" to "m' e",
            "rye" to "4' e", "gye" to "g' e", "je" to "dZ e",
            "dye" to "d' e", "bye" to "b' e", "pye" to "p' e", "fe" to "p\\ e",
            "tso" to "ts o", "fo" to "p\\ o",
            "kya" to "k' a", "sha" to "S a", "cha" to "tS a",
            "tya" to "t' a", "nya" to "J a", "hya" to "C a",
            "mya" to "m' a", "rya" to "4' a", "gya" to "g' a",
            "ja" to "dZ a", "dya" to "d' a", "bya" to "b' a",
            "pya" to "p' a", "fya" to "p\\' a",
            "kyu" to "k' M", "shu" to "S M", "chu" to "tS M",
            "tyu" to "t' M", "nyu" to "J M", "hyu" to "C M",
            "myu" to "m' M", "ryu" to "4' M", "gyu" to "g' M",
            "ju" to "dZ M", "dyu" to "d' M", "byu" to "b' M",
            "pyu" to "p' M", "fyu" to "p\\' M",
            "kyo" to "k' o", "sho" to "S o", "cho" to "tS o",
            "tyo" to "t' o", "nyo" to "J o", "hyo" to "C o",
            "myo" to "m' o", "ryo" to "4' o", "gyo" to "g' o",
            "jo" to "dZ o", "dyo" to "d' o", "byo" to "b' o",
            "pyo" to "p' o"
        )

        expected.forEach { (alias, phonemes) ->
            assertEquals("alias=$alias", phonemes, XsampaMapper.convert(alias, "jpn"))
        }
    }

    @Test
    fun mapsTheJapaneseGojuonInventoryToRecoveredVocaloidPhones() {
        val expected = linkedMapOf(
            "あ" to "a", "い" to "i", "う" to "M", "え" to "e", "お" to "o",
            "か" to "k a", "き" to "k' i", "く" to "k M", "け" to "k e", "こ" to "k o",
            "さ" to "s a", "し" to "S i", "す" to "s M", "せ" to "s e", "そ" to "s o",
            "た" to "t a", "ち" to "tS i", "つ" to "ts M", "て" to "t e", "と" to "t o",
            "な" to "n a", "に" to "J i", "ぬ" to "n M", "ね" to "n e", "の" to "n o",
            "は" to "h a", "ひ" to "C i", "ふ" to "p\\ M", "へ" to "h e", "ほ" to "h o",
            "ま" to "m a", "み" to "m' i", "む" to "m M", "め" to "m e", "も" to "m o",
            "ら" to "4 a", "り" to "4' i", "る" to "4 M", "れ" to "4 e", "ろ" to "4 o",
            "が" to "g a", "ぎ" to "g' i", "ぐ" to "g M", "げ" to "g e", "ご" to "g o",
            "ざ" to "dz a", "じ" to "dZ i", "ず" to "dz M", "ぜ" to "dz e", "ぞ" to "dz o",
            "だ" to "d a", "ぢ" to "dZ i", "づ" to "dz M", "で" to "d e", "ど" to "d o",
            "ば" to "b a", "び" to "b' i", "ぶ" to "b M", "べ" to "b e", "ぼ" to "b o",
            "ぱ" to "p a", "ぴ" to "p' i", "ぷ" to "p M", "ぺ" to "p e", "ぽ" to "p o",
            "や" to "j a", "ゆ" to "j M", "よ" to "j o",
            "わ" to "w a", "ゐ" to "w i", "ゑ" to "w e", "を" to "o"
        )

        expected.forEach { (lyric, phonemes) ->
            assertEquals("lyric=$lyric", phonemes, XsampaMapper.convert(lyric, "jpn"))
        }
    }

    @Test
    fun katakanaAndNativeSokuonAliasesUseTheSameG2paOutputs() {
        assertEquals("N\\", XsampaMapper.convert("ン", "jpn"))
        assertEquals("Sil", XsampaMapper.convert("ッ", "jpn"))
        assertEquals("p\\ a", XsampaMapper.convert("ファ", "jpn"))
        assertEquals("t' i", XsampaMapper.convert("ティ", "jpn"))
        assertEquals("w i", XsampaMapper.convert("ウィ", "jpn"))
        assertEquals("j e", XsampaMapper.convert("イェ", "jpn"))
        assertEquals("N\\", XsampaMapper.convert("ﾝ", "jpn"))
        assertEquals("S i", XsampaMapper.convert("ｼ", "jpn"))
        assertEquals("p\\ a", XsampaMapper.convert("ﾌｧ", "jpn"))
        assertEquals("N\\", XsampaMapper.convert("Ｎ", "jpn"))
        assertEquals("k' a", XsampaMapper.convert("ＫＹＡ", "jpn"))
        assertEquals("Sil", XsampaMapper.convert("xtsu", "jpn"))
        assertEquals("d' a", XsampaMapper.convert("dya", "jpn"))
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
