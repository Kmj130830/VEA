package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class G2paJapaneseNasalTailModeResolverTest {
    @Test
    fun exposesTheNativeVdmVoiceBankAiPredicate() {
        assertEquals(
            false,
            G2paJapaneseNasalTailModeResolver.isAiVoiceBankFromVdmMajorVersion(-1)
        )
        assertEquals(
            false,
            G2paJapaneseNasalTailModeResolver.isAiVoiceBankFromVdmMajorVersion(5)
        )
        assertEquals(
            true,
            G2paJapaneseNasalTailModeResolver.isAiVoiceBankFromVdmMajorVersion(6)
        )
    }

    @Test
    fun decodesVdmVoiceBankMajorVersionUsingTheNativeSignedThreshold() {
        assertEquals(
            0,
            G2paJapaneseNasalTailModeResolver.rawModeByteFromVdmVoiceBankMajorVersion(-1)
        )
        assertEquals(
            0,
            G2paJapaneseNasalTailModeResolver.rawModeByteFromVdmVoiceBankMajorVersion(5)
        )
        assertEquals(
            1,
            G2paJapaneseNasalTailModeResolver.rawModeByteFromVdmVoiceBankMajorVersion(6)
        )
        assertEquals(
            1,
            G2paJapaneseNasalTailModeResolver.rawModeByteFromVdmVoiceBankMajorVersion(Int.MAX_VALUE)
        )
        assertEquals(
            0,
            G2paJapaneseNasalTailModeResolver.rawModeByteFromVdmVoiceBankMajorVersion(Int.MIN_VALUE)
        )
    }

    @Test
    fun resolvesTheModeUsingTheExactActiveVoiceBankId() {
        var receivedId: String? = null
        val mode = G2paJapaneseNasalTailModeResolver.resolve(
            "megpoid-native",
            G2paJapaneseVoiceBankVersionProvider { voiceBankId ->
                receivedId = voiceBankId
                5
            }
        )

        assertEquals("megpoid-native", receivedId)
        assertEquals(G2paJapaneseNasalTailMode.CONTEXTUAL_NEXT_NOTE, mode)
    }

    @Test
    fun preservesAnEmptyButPresentVoiceBankIdAsTheLookupKey() {
        var receivedId: String? = null
        val mode = G2paJapaneseNasalTailModeResolver.resolve(
            "",
            G2paJapaneseVoiceBankVersionProvider { voiceBankId ->
                receivedId = voiceBankId
                6
            }
        )

        assertEquals("", receivedId)
        assertEquals(G2paJapaneseNasalTailMode.FIXED_NASAL, mode)
    }

    @Test
    fun missingTrackProviderOrBankEntryUsesNativeFixedFallback() {
        assertEquals(
            G2paJapaneseNasalTailMode.FIXED_NASAL,
            G2paJapaneseNasalTailModeResolver.resolve(
                null,
                G2paJapaneseVoiceBankVersionProvider { 5 }
            )
        )
        assertEquals(
            G2paJapaneseNasalTailMode.FIXED_NASAL,
            G2paJapaneseNasalTailModeResolver.resolve("bank-A", null)
        )
        assertEquals(
            G2paJapaneseNasalTailMode.FIXED_NASAL,
            G2paJapaneseNasalTailModeResolver.resolve(
                "missing-bank",
                G2paJapaneseVoiceBankVersionProvider { null }
            )
        )
    }

    @Test
    fun uninitializedButPresentVoiceBankVersionUsesItsNativeMajorMinusOneValue() {
        assertEquals(
            G2paJapaneseNasalTailMode.CONTEXTUAL_NEXT_NOTE,
            G2paJapaneseNasalTailModeResolver.resolve(
                "bank-uninitialized",
                G2paJapaneseVoiceBankVersionProvider { -1 }
            )
        )
    }

    @Test
    fun plannerOverloadUsesBankMajorVersionWithoutGuessingPerBankValues() {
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
            versionProvider = G2paJapaneseVoiceBankVersionProvider { 5 }
        )
        assertEquals("N'", contextual.updates.single().phonemes)

        val fixed = G2paJapaneseNasalTailUpdatePlanner.plan(
            cursorNotes = notes,
            range = range,
            managerLanguageId = 7,
            voiceBankId = "test-bank",
            versionProvider = G2paJapaneseVoiceBankVersionProvider { 6 }
        )
        assertEquals("N\\\\", fixed.updates.single().phonemes)
    }
}
