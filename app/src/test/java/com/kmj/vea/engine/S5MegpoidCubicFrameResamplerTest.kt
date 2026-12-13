package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidCubicFrameResamplerTest {
    @Test
    fun unitStepCopiesTheSourceVector() {
        val source = floatArrayOf(-10f, 0f, 10f, 20f, 30f, 40f)
        val result = S5MegpoidCubicFrameResampler.resample(source, 1.0f)

        assertArrayEquals(source, result, 0f)
    }

    @Test
    fun halfStepUsesCubicHermiteBetweenInteriorSamples() {
        val source = floatArrayOf(0f, 10f, 20f, 30f, 40f, 50f, 60f, 70f)
        val result = S5MegpoidCubicFrameResampler.resample(source, 0.5f)

        assertEquals(16, result.size)
        // Source index zero follows the native direct-copy boundary branch.
        assertEquals(0f, result[0], 0f)
        assertEquals(0f, result[1], 0f)
        assertEquals(10f, result[2], 0f)
        assertEquals(15f, result[3], 1e-5f)
        assertEquals(20f, result[4], 0f)
        assertEquals(25f, result[5], 1e-5f)
        // The final three-source-frame region is copied, not interpolated.
        assertEquals(50f, result[10], 0f)
        assertEquals(50f, result[11], 0f)
        assertEquals(60f, result[12], 0f)
    }

    @Test
    fun missingSentinelUsesTheNativeHalfFrameThreshold() {
        val missing = S5MegpoidCubicFrameResampler.MISSING_SAMPLE
        val source = floatArrayOf(0f, 10f, missing, 30f, 40f, 50f, 60f, 70f)
        val result = S5MegpoidCubicFrameResampler.resample(source, 0.25f)

        // At index 1 + 0.25, the missing right sample is replaced by left.
        assertEquals(10.234375f, result[5], 1e-6f)
        // At index 1 + 0.75 the same gap is preserved as missing.
        assertEquals(missing, result[7], 0f)
        // A missing left sample remains missing through the half-frame point.
        assertEquals(missing, result[9], 0f)
        // Past the half-frame point it adopts the right sample.
        assertEquals(29.765625f, result[11], 1e-6f)
    }

    @Test
    fun twoMissingNeighborsProduceMissingOutput() {
        val missing = S5MegpoidCubicFrameResampler.MISSING_SAMPLE
        val source = floatArrayOf(0f, missing, missing, 30f, 40f, 50f, 60f, 70f)
        val result = S5MegpoidCubicFrameResampler.resample(source, 0.5f)

        assertEquals(missing, result[2], 0f)
    }

    @Test
    fun downsamplingUsesNativeRoundedOutputCountAndBoundaryCopies() {
        val source = floatArrayOf(0f, 10f, 20f, 30f, 40f, 50f, 60f, 70f)
        val result = S5MegpoidCubicFrameResampler.resample(source, 1.5f)

        assertEquals(5, result.size)
        assertEquals(0f, result[0], 0f)
        assertEquals(15f, result[1], 1e-5f)
        assertEquals(30f, result[2], 0f)
        assertEquals(45f, result[3], 1e-5f)
        assertEquals(60f, result[4], 0f)
    }

    @Test
    fun emptyInputReturnsEmptyAndInvalidStepsAreRejected() {
        assertEquals(
            0,
            S5MegpoidCubicFrameResampler.resample(floatArrayOf(), 0.5f).size
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidCubicFrameResampler.resample(floatArrayOf(1f), 0f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidCubicFrameResampler.resample(floatArrayOf(1f), Float.NaN)
        }
    }
}
