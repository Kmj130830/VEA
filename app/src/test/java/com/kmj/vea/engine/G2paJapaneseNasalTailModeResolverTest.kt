package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class G2paJapaneseNasalTailModeResolverTest {
    @Test
    fun decodesVdmVoiceBankContextFlagUsingTheNativeSignedThreshold() {
        assertEquals(
            0,
            G2paJapaneseNasalTailModeResolver.rawModeByteFromVdmVoiceBankField30(-1)
        )
        assertEquals(
            0,
            G2paJapaneseNasalTailModeResolver.rawModeByteFromVdmVoiceBankField30(5)
        )
        assertEquals(
            1,
            G2paJapaneseNasalTailModeResolver.rawModeByteFromVdmVoiceBankField30(6)
        )
        assertEquals(
            1,
            G2paJapaneseNasalTailModeResolver.rawModeByteFromVdmVoiceBankField30(Int.MAX_VALUE)
        )
    }

    @Test
    fun resolvesTheModeUsingTheExactActiveVoiceBankId() {
        var receivedId: String? = null
        val mode = G2paJapaneseNasalTailModeResolver.resolve("megpoid-native",
            G2paJapaneseVoiceBankModeProvider { voiceBankId ->
                receivedId = voiceBankId
                0
            })

        assertEquals("megpoid-native", receivedId)
        assertEquals(G2paJapaneseNasalTailMode.CONTEXTUAL_NEXT_NOTE, mode)
    }

    @Test
    fun preservesAnEmptyButPresentVoiceBankIdAsTheLookupKey() {
        var receivedId: String? = null
        val mode = G2paJapaneseNasalTailModeResolver.resolve("",
            G2paJapaneseVoiceBankModeProvider { voiceBankId ->
                receivedId = voiceBankId
                2
            })

        assertEquals("", receivedId)
        assertEquals(G2paJapaneseNasalTailMode.FIXED_NASAL, mode)
    }

    @Test
    fun missingTrackProviderOrBankEntryUsesNativeFixedFallback() {
        assertEquals(
            G2paJapaneseNasalTailMode.FIXED_NASAL,
            G2paJapaneseNasalTailModeResolver.resolve(null,
                G2paJapaneseVoiceBankModeProvider { 0 })
        )
        assertEquals(
            G2paJapaneseNasalTailMode.FIXED_NASAL,
            G2paJapaneseNasalTailModeResolver.resolve("bank-A", null)
        )
        assertEquals(
            G2paJapaneseNasalTailMode.FIXED_NASAL,
            G2paJapaneseNasalTailModeResolver.resolve("missing-bank",
                G2paJapaneseVoiceBankModeProvider { null })
        )
    }

    @Test
    fun rejectsProviderValuesThatAreNotUnsignedBytes() {
        assertTrue(runCatching {
            G2paJapaneseNasalTailModeResolver.resolve("bank-A",
                G2paJapaneseVoiceBankModeProvider { 0x100 })
        }.isFailure)
    }

    @Test
    fun plannerOverloadUsesBankContextWithoutGuessingPerBankValues() {
        val notes = listOf(
            G2paNoteSnapshot(
                lyric = "ん",
                phonemes = "",
                phonemeWriteBlocked = false,
                phonemesValid = false,
                languageId = 7
            ),
            G2paNoteSnapshot(
                lyric = "き",
                phonemes = "",
                phonemeWriteBlocked = false,
                phonemesValid = true,
                languageId = 7
            )
        )
        val range = G2paJapaneseNasalTailRange(startInclusive = 0, endExclusive = 1)

        val contextual = G2paJapaneseNasalTailUpdatePlanner.plan(
            cursorNotes = notes,
            range = range,
            managerLanguageId = 7,
            voiceBankId = "test-bank",
            modeProvider = G2paJapaneseVoiceBankModeProvider { 0 }
        )
        assertEquals("N\u0027", contextual.updates.single().phonemes)

        val fixed = G2paJapaneseNasalTailUpdatePlanner.plan(
            cursorNotes = notes,
            range = range,
            managerLanguageId = 7,
            voiceBankId = "test-bank",
            modeProvider = G2paJapaneseVoiceBankModeProvider { null }
        )
        assertEquals("N\\", fixed.updates.single().phonemes)
    }
}
