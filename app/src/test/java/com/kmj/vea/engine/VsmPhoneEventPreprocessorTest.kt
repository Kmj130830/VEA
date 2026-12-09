package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VsmPhoneEventPreprocessorTest {
    private fun event(start: Double, end: Double, label: String, flags: Int = 0) =
        VsmPhoneEvent(start, end, label, flags)

    @Test
    fun rewritesLeadingBreakToSilence() {
        val input = listOf(event(0.0, 0.04, "br", 7))

        val output = VsmPhoneEventPreprocessor.preprocess(input)

        assertEquals(1, output.size)
        assertEquals("sil", output.single().phoneLabel)
        assertEquals(0.0, output.single().startSeconds, 1e-9)
        assertEquals(0.04, output.single().endSeconds, 1e-9)
        assertEquals(7, output.single().opaqueSourceU32)
    }

    @Test
    fun mergesBreakAfterSilenceIntoPreviousSilence() {
        val input = listOf(
            event(0.0, 0.03, "sil", 10),
            event(0.03, 0.08, "br", 11),
            event(0.08, 0.12, "a", 12)
        )

        val output = VsmPhoneEventPreprocessor.preprocess(input)

        assertEquals(listOf("sil", "a"), output.map { it.phoneLabel })
        assertEquals(0.08, output[0].endSeconds, 1e-9)
        assertEquals(10, output[0].opaqueSourceU32)
    }

    @Test
    fun convertsNonLeadingBreakToSilence() {
        val input = listOf(
            event(0.0, 0.03, "a"),
            event(0.03, 0.06, "br")
        )

        val output = VsmPhoneEventPreprocessor.preprocess(input)

        assertEquals(listOf("a", "sil"), output.map { it.phoneLabel })
    }

    @Test
    fun removesHyphenRowsAndEndsEachKeptRowAtNextKeptStart() {
        val input = listOf(
            event(0.00, 0.05, "a", 1),
            event(0.05, 0.10, "-", 2),
            event(0.10, 0.15, "i", 3),
            event(0.15, 0.20, "u", 4)
        )

        val output = VsmPhoneEventPreprocessor.preprocess(input)

        assertEquals(listOf("a", "i", "u"), output.map { it.phoneLabel })
        assertEquals(0.10, output[0].endSeconds, 1e-9)
        assertEquals(0.15, output[1].endSeconds, 1e-9)
        assertEquals(0.20, output[2].endSeconds, 1e-9)
        assertEquals(listOf(1, 3, 4), output.map { it.opaqueSourceU32 })
    }

    @Test
    fun usesFinalPreFilterEndpointWhenLastRowIsHyphen() {
        val input = listOf(
            event(0.00, 0.03, "a"),
            event(0.03, 0.08, "-")
        )

        val output = VsmPhoneEventPreprocessor.preprocess(input)

        assertEquals(1, output.size)
        assertEquals(0.08, output.single().endSeconds, 1e-9)
    }

    @Test
    fun dropsEventsShorterThanNativeOneMillisecondThreshold() {
        val input = listOf(
            event(0.00, 0.0005, "a"),
            event(0.0005, 0.0020, "i")
        )

        val output = VsmPhoneEventPreprocessor.preprocess(input)

        assertEquals(listOf("i"), output.map { it.phoneLabel })
    }

    @Test
    fun exactCaseSensitiveSpecialLabelsArePreserved() {
        val input = listOf(event(0.0, 0.02, "BR"), event(0.02, 0.04, "- "))

        val output = VsmPhoneEventPreprocessor.preprocess(input)

        assertEquals(listOf("BR", "- "), output.map { it.phoneLabel })
    }

    @Test
    fun dropsReversedIntervalsInsteadOfRejectingTheWholeBatch() {
        val input = listOf(event(0.10, 0.05, "invalid"))

        val output = VsmPhoneEventPreprocessor.preprocess(input)

        assertTrue(output.isEmpty())
    }

    @Test
    fun preservesOpaqueFieldsFromTheNativePhoneInputRecord() {
        val source = VsmPhoneEvent(
            startSeconds = 0.0,
            endSeconds = 0.02,
            phoneLabel = "a",
            opaqueSourceU32 = 0x76543210,
            opaqueSourceF32 = 0.375f,
            opaqueSourceU8At14 = 0xA5,
            opaqueSourceU8At15 = 0x5A
        )

        val output = VsmPhoneEventPreprocessor.preprocess(listOf(source)).single()

        assertEquals(source.opaqueSourceU32, output.opaqueSourceU32)
        assertEquals(source.opaqueSourceF32, output.opaqueSourceF32, 0f)
        assertEquals(source.opaqueSourceU8At14, output.opaqueSourceU8At14)
        assertEquals(source.opaqueSourceU8At15, output.opaqueSourceU8At15)
    }

    @Test
    fun rejectsNonFiniteOrOutOfRangeOpaqueSourceFields() {
        assertThrows(IllegalArgumentException::class.java) {
            VsmPhoneEvent(0.0, 0.02, "a", 0, Float.NaN)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VsmPhoneEvent(0.0, 0.02, "a", 0, 0f, -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VsmPhoneEvent(0.0, 0.02, "a", 0, 0f, 0, 256)
        }
    }

    @Test
    fun breakToSilenceNormalizationPreservesOpaqueSourceFields() {
        val source = VsmPhoneEvent(
            startSeconds = 0.0,
            endSeconds = 0.025,
            phoneLabel = "br",
            opaqueSourceU32 = 0x10203040,
            opaqueSourceF32 = 0.625f,
            opaqueSourceU8At14 = 0x12,
            opaqueSourceU8At15 = 0x34
        )

        val normalized = VsmPhoneEventPreprocessor.preprocess(listOf(source)).single()

        assertEquals("sil", normalized.phoneLabel)
        assertEquals(source.opaqueSourceU32, normalized.opaqueSourceU32)
        assertEquals(source.opaqueSourceF32, normalized.opaqueSourceF32, 0f)
        assertEquals(source.opaqueSourceU8At14, normalized.opaqueSourceU8At14)
        assertEquals(source.opaqueSourceU8At15, normalized.opaqueSourceU8At15)
    }

    @Test
    fun frameRenderPathRewritesBreaksButKeepsHyphenRows() {
        val input = listOf(
            event(0.0, 0.02, "br", 1),
            event(0.02, 0.04, "-", 2)
        )

        val output = VsmPhoneEventPreprocessor.preprocessFrameRenderEvents(input)

        assertEquals(listOf("sil", "-"), output.map { it.phoneLabel })
        assertEquals(listOf(1, 2), output.map { it.opaqueSourceU32 })
    }

    @Test
    fun frameRenderPathMergesBreakAfterExistingSilence() {
        val input = listOf(
            event(0.0, 0.01, "sil", 10),
            event(0.01, 0.02, "br", 11),
            event(0.02, 0.03, "a", 12)
        )

        val output = VsmPhoneEventPreprocessor.preprocessFrameRenderEvents(input)

        assertEquals(listOf("sil", "a"), output.map { it.phoneLabel })
        assertEquals(0.02, output[0].endSeconds, 1e-9)
        assertEquals(10, output[0].opaqueSourceU32)
    }

    @Test
    fun frameRenderPathFiltersByOriginalDurationBeforeRewritingEndpoints() {
        val input = listOf(
            event(0.0, 0.01, "a", 1),
            event(0.01, 0.0105, "i", 2),
            event(0.02, 0.03, "u", 3)
        )

        val output = VsmPhoneEventPreprocessor.preprocessFrameRenderEvents(input)

        assertEquals(listOf("a", "u"), output.map { it.phoneLabel })
        assertEquals(0.02, output[0].endSeconds, 1e-9)
        assertEquals(0.03, output[1].endSeconds, 1e-9)
    }

    @Test
    fun frameRenderPathUsesNextRetainedStartAndKeepsFinalSourceEnd() {
        val input = listOf(
            event(0.0, 0.01, "a", 1),
            event(0.01, 0.02, "-", 2),
            event(0.025, 0.04, "i", 3)
        )

        val output = VsmPhoneEventPreprocessor.preprocessFrameRenderEvents(input)

        assertEquals(listOf("a", "-", "i"), output.map { it.phoneLabel })
        assertEquals(0.01, output[0].endSeconds, 1e-9)
        assertEquals(0.025, output[1].endSeconds, 1e-9)
        assertEquals(0.04, output[2].endSeconds, 1e-9)
    }

    @Test
    fun emptyInputProducesEmptyOutput() {
        assertTrue(VsmPhoneEventPreprocessor.preprocess(emptyList()).isEmpty())
    }
}
