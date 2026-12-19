package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class S5MegpoidNativeInterpolationWeightsBuilderTest {
    @Test
    fun buildsDirectSingleShapeKernelAndAppliesPerOutputMultiplier() {
        val result = S5MegpoidNativeInterpolationWeightsBuilder.buildDirect(
            phaseDifferencesRadians = floatArrayOf(0.5f, 0.5f),
            perOutputMultipliers = floatArrayOf(2.0f, 0.5f),
            parameters = S5MegpoidNativeInterpolationParameters(
                geometryScalar = 8,
                currentFrequency = 1.0f,
                interpolationShapeCount = 1,
                interpolationOffset = 0
            )
        )

        assertEquals(4.0f, result.frequencyLimit, 0f)
        assertEquals(kotlin.math.sqrt(0.5f), result.normalizationScale, 1e-6f)
        assertEquals(0.0f, result.interpolationTapCount, 0f)
        assertArrayEquals(
            floatArrayOf(0.22823207f, 0.22823207f),
            result.kernelWeights,
            1e-6f
        )
        assertArrayEquals(
            floatArrayOf(0.45646414f, 0.11411604f),
            result.weightedOutput,
            1e-6f
        )
    }

    @Test
    fun buildsGeneralizedMultiShapeKernelWithNativeTapCount() {
        val result = S5MegpoidNativeInterpolationWeightsBuilder.buildDirect(
            phaseDifferencesRadians = floatArrayOf(0.4f),
            perOutputMultipliers = floatArrayOf(1.0f),
            parameters = S5MegpoidNativeInterpolationParameters(
                geometryScalar = 12,
                currentFrequency = 1.0f,
                interpolationShapeCount = 2,
                interpolationOffset = 0
            )
        )

        assertEquals(6.0f, result.frequencyLimit, 0f)
        assertEquals(4.0f, result.interpolationTapCount, 0f)
        assertArrayEquals(floatArrayOf(0.13812487f), result.weightedOutput, 1e-6f)
    }

    @Test
    fun usesNativeSmallDenominatorFallbackForGeneralizedShape() {
        val result = S5MegpoidNativeInterpolationWeightsBuilder.buildDirect(
            phaseDifferencesRadians = floatArrayOf((Math.PI / 2.0).toFloat()),
            perOutputMultipliers = floatArrayOf(1.0f),
            parameters = S5MegpoidNativeInterpolationParameters(
                geometryScalar = 16,
                currentFrequency = 1.0f,
                interpolationShapeCount = 4,
                interpolationOffset = 1
            )
        )

        assertEquals(8.0f, result.frequencyLimit, 0f)
        assertEquals(2.0f, result.interpolationTapCount, 0f)
        assertArrayEquals(floatArrayOf(0.1f), result.weightedOutput, 1e-5f)
    }

    @Test
    fun producesZeroWhenGeneralizedTapRangeIsEmpty() {
        val result = S5MegpoidNativeInterpolationWeightsBuilder.buildDirect(
            phaseDifferencesRadians = floatArrayOf(0.4f),
            perOutputMultipliers = floatArrayOf(1.0f),
            parameters = S5MegpoidNativeInterpolationParameters(
                geometryScalar = 4,
                currentFrequency = 1.0f,
                interpolationShapeCount = 4,
                interpolationOffset = 10
            )
        )

        assertEquals(0.0f, result.interpolationTapCount, 0f)
        assertArrayEquals(floatArrayOf(0.0f), result.weightedOutput, 0f)
    }

    @Test
    fun zeroPhaseDifferenceProducesZeroWhenNativeKernelDenominatorIsSingular() {
        val result = S5MegpoidNativeInterpolationWeightsBuilder.buildDirect(
            phaseDifferencesRadians = floatArrayOf(0.0f),
            perOutputMultipliers = floatArrayOf(7.0f),
            parameters = S5MegpoidNativeInterpolationParameters(
                geometryScalar = 8,
                currentFrequency = 1.0f,
                interpolationShapeCount = 0,
                interpolationOffset = 0
            )
        )

        assertArrayEquals(floatArrayOf(0.0f), result.kernelWeights, 0f)
        assertArrayEquals(floatArrayOf(0.0f), result.weightedOutput, 0f)
    }

    @Test
    fun nonPositiveFrequencyUsesNativeZeroOutputGate() {
        val result = S5MegpoidNativeInterpolationWeightsBuilder.buildDirect(
            phaseDifferencesRadians = floatArrayOf(0.25f, -0.5f),
            perOutputMultipliers = floatArrayOf(1.0f, 1.0f),
            parameters = S5MegpoidNativeInterpolationParameters(
                geometryScalar = 8,
                currentFrequency = 0.0f,
                interpolationShapeCount = 1,
                interpolationOffset = 0
            )
        )

        assertArrayEquals(floatArrayOf(0.0f, 0.0f), result.kernelWeights, 0f)
        assertArrayEquals(floatArrayOf(0.0f, 0.0f), result.weightedOutput, 0f)
    }

    @Test
    fun recursiveBranchUsesPreviousRawKernelAndDoubleAccumulator() {
        val result = S5MegpoidNativeInterpolationWeightsBuilder.buildRecursive(
            phaseDifferencesRadians = floatArrayOf(0.5f, 0.25f, -0.5f),
            perOutputMultipliers = floatArrayOf(2.0f, 0.5f, 1.0f),
            parameters = S5MegpoidNativeInterpolationParameters(
                geometryScalar = 8,
                currentFrequency = 1.0f,
                interpolationShapeCount = 1,
                interpolationOffset = 0
            ),
            recursiveCoefficientA = 0.5,
            recursiveCoefficientB = 0.25
        )

        assertArrayEquals(
            floatArrayOf(0.22823207f, 0.15909472f, -0.22823207f),
            result.rawKernelBuffer,
            1e-6f
        )
        assertEquals(0.114116036740083, result.accumulatorTrace[0], 1e-12)
        assertEquals(0.22219241071329343, result.accumulatorTrace[1], 1e-12)
        assertEquals(0.02097943072643005, result.accumulatorTrace[2], 1e-12)
        assertArrayEquals(
            floatArrayOf(0.22823207f, 0.11109620f, 0.02097943f),
            result.weightedOutput,
            1e-6f
        )
    }

    @Test
    fun recursiveBranchStartsFromZeroHistoryForEachInvocation() {
        val parameters = S5MegpoidNativeInterpolationParameters(
            geometryScalar = 8,
            currentFrequency = 1.0f,
            interpolationShapeCount = 1,
            interpolationOffset = 0
        )

        val first = S5MegpoidNativeInterpolationWeightsBuilder.buildRecursive(
            phaseDifferencesRadians = floatArrayOf(0.5f, 0.25f),
            perOutputMultipliers = floatArrayOf(1f, 1f),
            parameters = parameters,
            recursiveCoefficientA = 0.5,
            recursiveCoefficientB = 0.25
        )
        val second = S5MegpoidNativeInterpolationWeightsBuilder.buildRecursive(
            phaseDifferencesRadians = floatArrayOf(0.5f),
            perOutputMultipliers = floatArrayOf(1f),
            parameters = parameters,
            recursiveCoefficientA = 0.5,
            recursiveCoefficientB = 0.25
        )

        assertEquals(first.rawKernelBuffer[0], second.rawKernelBuffer[0], 0f)
        assertEquals(first.accumulatorTrace[0], second.accumulatorTrace[0], 0.0)
        assertEquals(first.weightedOutput[0], second.weightedOutput[0], 0f)
    }

    @Test
    fun recursiveBranchRejectsNonFiniteCoefficients() {
        val parameters = S5MegpoidNativeInterpolationParameters(
            geometryScalar = 8,
            currentFrequency = 1.0f,
            interpolationShapeCount = 1,
            interpolationOffset = 0
        )
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeInterpolationWeightsBuilder.buildRecursive(
                phaseDifferencesRadians = floatArrayOf(0.5f),
                perOutputMultipliers = floatArrayOf(1f),
                parameters = parameters,
                recursiveCoefficientA = Double.NaN,
                recursiveCoefficientB = 0.25
            )
        }
    }

    @Test
    fun rejectsMismatchedAndNonFiniteInputs() {
        val parameters = S5MegpoidNativeInterpolationParameters(
            geometryScalar = 8,
            currentFrequency = 1.0f,
            interpolationShapeCount = 1,
            interpolationOffset = 0
        )
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeInterpolationWeightsBuilder.buildDirect(
                floatArrayOf(0.5f),
                floatArrayOf(),
                parameters
            )
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeInterpolationWeightsBuilder.buildDirect(
                floatArrayOf(Float.NaN),
                floatArrayOf(1.0f),
                parameters
            )
        }
    }
}
