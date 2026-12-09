package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class S5ApiFramePitchInputsBuilderTest {
    @Test
    fun buildsF0GateAndGaussianRowsFromTheSamePreparedEvents() {
        val result = S5ApiFramePitchInputsBuilder.build(
            sourceEvents = listOf(
                event(0.0, 0.006, "a", 220f, flagAt15 = 0),
                event(0.006, 0.010, "SIL", 0f, flagAt15 = 0)
            ),
            framePeriodSeconds = 0.004f,
            distributionWidth = 2,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 500f
        )

        assertEquals(2, result.preparedEvents.size)
        assertEquals(3, result.frameCount)
        assertArrayEquals(floatArrayOf(220f, 220f, 0f), result.fundamentalFrequencyHzByFrame, 0f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), result.gateByFrame, 0f)
        assertArrayEquals(
            S5ApiFramePitchDistributionBuilder.buildFrameMajor(
                fundamentalFrequencyHzByFrame = result.fundamentalFrequencyHzByFrame,
                distributionWidth = 2,
                minimumFrequencyHz = 100f,
                maximumFrequencyHz = 500f
            ),
            result.gaussianDistributionByFrame,
            0f
        )
        assertEquals(1f, result.pitchTailScaleAt(2), 0f)
    }

    @Test
    fun bothTracksUseTheSameBreakAndShortEventPreprocessing() {
        val result = S5ApiFramePitchInputsBuilder.build(
            sourceEvents = listOf(
                event(0.0, 0.015625, "a", 220f),
                event(0.015625, 0.016125, "i", 330f, flagAt15 = 1),
                event(0.03125, 0.046875, "br", 0f)
            ),
            framePeriodSeconds = 0.015625f,
            distributionWidth = 2,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 500f
        )

        assertEquals(listOf("a", "sil"), result.preparedEvents.map { it.phoneLabel })
        assertArrayEquals(floatArrayOf(220f, 220f, 0f), result.fundamentalFrequencyHzByFrame, 0f)
        assertArrayEquals(floatArrayOf(0f, 0f, 1f), result.gateByFrame, 0f)
        assertEquals(result.fundamentalFrequencyHzByFrame.size, result.gateByFrame.size)
    }

    private fun event(
        start: Double,
        end: Double,
        label: String,
        f0Hz: Float,
        flagAt15: Int = 0
    ) = VsmPhoneEvent(
        startSeconds = start,
        endSeconds = end,
        phoneLabel = label,
        opaqueSourceU32 = 0,
        opaqueSourceF32 = f0Hz,
        opaqueSourceU8At15 = flagAt15
    )
}
