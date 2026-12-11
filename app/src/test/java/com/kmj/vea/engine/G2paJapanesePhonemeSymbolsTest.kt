package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class G2paJapanesePhonemeSymbolsTest {
    @Test
    fun fixedNasalUsesAsciiBackslashCodePoint() {
        val symbol = G2paJapanesePhonemeSymbols.NASAL_FIXED

        assertEquals("N\\", symbol)
        assertEquals(0x005C, symbol[1].code)
        assertFalse(symbol.any { it.code == 0x00A5 })
        assertTrue(G2paJapanesePhonemeSymbols.isExactFixedNasal(symbol))
    }

    @Test
    fun contextTablePreservesDistinctJapaneseNasalOutputs() {
        assertEquals(
            listOf("N\\", "N'", "N", "m'", "m", "J", "n"),
            listOf(
                G2paJapanesePhonemeSymbols.NASAL_BEFORE_VOWEL_OR_H_SERIES,
                G2paJapanesePhonemeSymbols.NASAL_BEFORE_KI_GI_SERIES,
                G2paJapanesePhonemeSymbols.NASAL_BEFORE_K_G_SERIES,
                G2paJapanesePhonemeSymbols.NASAL_BEFORE_MI_BI_PI_SERIES,
                G2paJapanesePhonemeSymbols.NASAL_BEFORE_M_B_P_SERIES,
                G2paJapanesePhonemeSymbols.NASAL_BEFORE_NI_SERIES,
                G2paJapanesePhonemeSymbols.NASAL_CONTEXT_FALLBACK
            )
        )
    }

    @Test
    fun yenSignIsNotAcceptedAsTheInternalFixedNasalSymbol() {
        assertFalse(G2paJapanesePhonemeSymbols.isExactFixedNasal("N¥"))
    }
}
