package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidPhaseTrackAccumulatorTest {
    @Test
    fun integratesLinearlyInterpolatedF0AndSelectsNativeMidpoint() {
        val accumulator = S5MegpoidPhaseTrackAccumulator(
            frameSamples = 4,
            sampleRateHz = 32_000
        )

        val result = accumulator.processFrame(currentFrequencyHz = 400f)

        val expected = floatArrayOf(
            0f,
            (100f * S5MegpoidPhaseTrackAccumulator.TWO_PI) / 32_000f,
            ((100f + 200f) * S5MegpoidPhaseTrackAccumulator.TWO_PI) / 32_000f,
            ((100f + 200f + 300f) * S5MegpoidPhaseTrackAccumulator.TWO_PI) / 32_000f
        )
        assertArrayEquals(expected, result.copyPhaseTrackRadians(), 1e-7f)
        assertEquals(expected[2], result.rawThetaCenterRadians, 0f)
        assertEquals(expected[3], result.endingPhaseRadians, 0f)
        assertEquals(400f, result.previousFrequencyHz, 0f)
        assertTrue(result.phaseTrackingEnabled)
    }

    @Test
    fun carriesEndingPhaseAndPreviousF0IntoNextFrame() {
        val accumulator = S5MegpoidPhaseTrackAccumulator(
            frameSamples = 4,
            sampleRateHz = 32_000
        )
        val first = accumulator.processFrame(400f)
        val second = accumulator.processFrame(800f)

        val expectedFirstAdvance =
            (400f * S5MegpoidPhaseTrackAccumulator.TWO_PI) / 32_000f
        val expectedSecondFirst = (
            first.endingPhaseRadians + expectedFirstAdvance
            ) % S5MegpoidPhaseTrackAccumulator.TWO_PI

        assertEquals(expectedSecondFirst, second.copyPhaseTrackRadians()[0], 1e-7f)
        assertEquals(800f, accumulator.snapshotState().previousFrequencyHz, 0f)
        assertEquals(second.endingPhaseRadians, accumulator.snapshotState().endingPhaseRadians, 0f)
    }

    @Test
    fun wrapsPhaseIntoNativeZeroToTwoPiRange() {
        val accumulator = S5MegpoidPhaseTrackAccumulator(
            frameSamples = 1,
            sampleRateHz = 32_000,
            initialPhaseRadians = 6.2f,
            initialPreviousFrequencyHz = 440f
        )

        val result = accumulator.processFrame(440f)
        val phase = result.rawThetaCenterRadians

        assertTrue(phase >= 0f)
        assertTrue(phase < S5MegpoidPhaseTrackAccumulator.TWO_PI)
    }

    @Test
    fun disabledTrackingReturnsZeroWithoutAdvancingState() {
        val accumulator = S5MegpoidPhaseTrackAccumulator(
            frameSamples = 3,
            sampleRateHz = 32_000,
            initialPhaseRadians = 1f,
            initialPreviousFrequencyHz = 220f
        )
        val before = accumulator.snapshotState()

        val disabled = accumulator.processFrame(
            currentFrequencyHz = 440f,
            phaseTrackingEnabled = false
        )

        assertFalse(disabled.phaseTrackingEnabled)
        assertEquals(0f, disabled.rawThetaCenterRadians, 0f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), disabled.copyPhaseTrackRadians(), 0f)
        assertEquals(before, accumulator.snapshotState())
    }

    @Test
    fun resetRestoresSuppliedInitialPhaseAndPreviousF0() {
        val accumulator = S5MegpoidPhaseTrackAccumulator(
            frameSamples = 2,
            sampleRateHz = 32_000
        )
        accumulator.processFrame(440f)
        accumulator.reset(initialPhaseRadians = 0.5f, initialPreviousFrequencyHz = 330f)

        assertEquals(
            S5MegpoidPhaseTrackState(0.5f, 330f),
            accumulator.snapshotState()
        )
    }
}
