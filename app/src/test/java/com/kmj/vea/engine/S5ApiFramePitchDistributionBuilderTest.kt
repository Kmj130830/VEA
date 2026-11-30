package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp

class S5ApiFramePitchDistributionBuilderTest {
    @Test
    fun createsLowerInclusiveUpperExclusiveGaussianPitchGrid() {
        val actual = S5ApiFramePitchDistributionBuilder.build(
            distributionWidth = 4,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 500f,
            fundamentalFrequencyHz = 200f
        )
        val expected = floatArrayOf(
            exp(-0.5f),
            1f,
            exp(-0.5f),
            exp(-2f)
        )
        assertArrayEquals(expected, actual, 1.0e-7f)
    }

    @Test
    fun preservesNativeUnnormalizedGaussianAmplitudeAndZeroFrequencyInput() {
        val actual = S5ApiFramePitchDistributionBuilder.build(
            distributionWidth = 4,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 500f,
            fundamentalFrequencyHz = 0f
        )
        assertArrayEquals(
            floatArrayOf(exp(-0.5f), exp(-2f), exp(-4.5f), exp(-8f)),
            actual,
            1.0e-7f
        )
        assertTrue(actual.sum() < 1f)
    }

    @Test
    fun usesTheMinimumAndMaximumOnlyToDefineTheGridNotAsBothEndpoints() {
        val actual = S5ApiFramePitchDistributionBuilder.build(
            distributionWidth = 2,
            minimumFrequencyHz = 80f,
            maximumFrequencyHz = 280f,
            fundamentalFrequencyHz = 280f
        )
        assertArrayEquals(floatArrayOf(exp(-2f), exp(-0.5f)), actual, 1.0e-7f)
    }

    @Test
    fun rejectsInvalidNativeStateDimensionsAndFrequencies() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFramePitchDistributionBuilder.build(0, 100f, 500f, 200f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFramePitchDistributionBuilder.build(4, 500f, 100f, 200f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFramePitchDistributionBuilder.build(4, 100f, 500f, Float.NaN)
        }
    }

    @Test
    fun acceptsNativeZeroMinimumAndNegativeUnvoicedFrequencySentinel() {
        val actual = S5ApiFramePitchDistributionBuilder.build(
            distributionWidth = 2,
            minimumFrequencyHz = 0f,
            maximumFrequencyHz = 200f,
            fundamentalFrequencyHz = -1f
        )
        assertArrayEquals(
            floatArrayOf(exp(-1f / 20000f), exp(-10201f / 20000f)),
            actual,
            1.0e-7f
        )
    }


    @Test
    fun buildsMultiplePitchRowsInFrameMajorOrder() {
        val fundamentals = floatArrayOf(200f, 400f)
        val actual = S5ApiFramePitchDistributionBuilder.buildFrameMajor(
            fundamentalFrequencyHzByFrame = fundamentals,
            distributionWidth = 2,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 500f
        )
        val first = S5ApiFramePitchDistributionBuilder.build(2, 100f, 500f, 200f)
        val second = S5ApiFramePitchDistributionBuilder.build(2, 100f, 500f, 400f)
        assertArrayEquals(first + second, actual, 0f)
    }

    @Test
    fun returnsAnEmptyFrameMajorMatrixForNoFramesAndRejectsNonFiniteTrack() {
        assertArrayEquals(
            FloatArray(0),
            S5ApiFramePitchDistributionBuilder.buildFrameMajor(
                fundamentalFrequencyHzByFrame = FloatArray(0),
                distributionWidth = 4,
                minimumFrequencyHz = 100f,
                maximumFrequencyHz = 500f
            ),
            0f
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFramePitchDistributionBuilder.buildFrameMajor(
                fundamentalFrequencyHzByFrame = floatArrayOf(100f, Float.NaN),
                distributionWidth = 4,
                minimumFrequencyHz = 100f,
                maximumFrequencyHz = 500f
            )
        }
    }

}
