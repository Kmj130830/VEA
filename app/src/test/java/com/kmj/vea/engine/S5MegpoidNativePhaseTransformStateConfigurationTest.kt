package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidNativePhaseTransformStateConfigurationTest {
    private fun arguments(
        shapeCount: Int = 0,
        nextStateIndex: Int = 0,
        recursiveFrequency: Float = 0f,
        recursiveMode: Int = 0
    ) = S5MegpoidNativePhaseTransformConstructorArguments(
        frameSampleCount = 320,
        windowGeometry = 1024,
        fftSize = 1024,
        phaseScale = 32_000f,
        windowCoreLength = 0,
        invertOddComplexBins = true,
        windowShapeMode = 0,
        interpolationShapeCount = shapeCount,
        nextStateIndex = nextStateIndex,
        recursiveFrequency = recursiveFrequency,
        recursiveMode = recursiveMode
    )

    @Test
    fun mapsSingleStateConstructorToDirectInterpolationAndNativeRingGeometry() {
        val config = S5MegpoidNativePhaseTransformStateConfiguration.build(arguments())

        assertEquals(320, config.frameSampleCount)
        assertEquals(1024, config.windowGeometry)
        assertEquals(1024, config.fftSize)
        assertEquals(32_000, config.frequencyGeometryScalar)
        assertEquals(512, config.fftHalfSize)
        assertEquals(5, config.phaseHistoryLagBlocks) // ceil(1024 / 320) + 1
        assertEquals(352, config.phaseHistoryLeftPadding)
        assertEquals(4095, config.phaseHistoryMask)
        assertEquals(4096, config.phaseHistoryCapacity)
        assertEquals(0, config.interpolationShapeCount)
        assertEquals(0, config.interpolationOffset)
        assertTrue(config.invertOddComplexBins)
        assertFalse(config.recursiveModeEnabled)

        val window = config.copyFrameWindow()
        assertEquals(1024, window.size)
        assertEquals(0f, window.first(), 0f)
        assertEquals(0f, window.last(), 0f)
        assertArrayEquals(
            window,
            config.copyFrameWindow(),
            0f
        )
    }

    @Test
    fun ringMaskUsesTheConstructor'sExactCeilAndPaddingEquation() {
        val config = S5MegpoidNativePhaseTransformStateConfiguration.build(
            arguments().copy(
                frameSampleCount = 512,
                windowGeometry = 1024,
                fftSize = 1024
            )
        )

        // ceil(1024 / 512) = 2; state lag block count = 2 + 1.
        // uVar3 = (2 + 2) * 512 + 256 + 1024 + 512 - 1 = 3839.
        assertEquals(3, config.phaseHistoryLagBlocks)
        assertEquals(256, config.phaseHistoryLeftPadding)
        assertEquals(4095, config.phaseHistoryMask)
        assertEquals(4096, config.phaseHistoryCapacity)
    }

    @Test
    fun mapsMultiStateCountAndCyclicIndexToNativeInterpolationShapeAndOffset() {
        val first = S5MegpoidNativePhaseTransformStateConfiguration.build(
            arguments(shapeCount = 5, nextStateIndex = 1)
        )
        val wrapped = S5MegpoidNativePhaseTransformStateConfiguration.build(
            arguments(shapeCount = 5, nextStateIndex = 0)
        )

        assertEquals(5, first.interpolationShapeCount)
        assertEquals(1, first.interpolationOffset)
        assertEquals(5, wrapped.interpolationShapeCount)
        // Native replaces param10 with param9 only when param10 < 1.
        assertEquals(5, wrapped.interpolationOffset)
    }

    @Test
    fun exposesNativeGeometryScaleToExistingInterpolationKernel() {
        val config = S5MegpoidNativePhaseTransformStateConfiguration.build(arguments())
        val parameters = config.interpolationParameters(currentFrequencyHz = 440f)

        assertEquals(32_000, parameters.geometryScalar)
        assertEquals(440f, parameters.currentFrequency, 0f)
        assertEquals(0, parameters.interpolationShapeCount)
        assertEquals(0, parameters.interpolationOffset)
    }

    @Test
    fun buildsRecursiveCoefficientsUsingNativeDoubleFormula() {
        val config = S5MegpoidNativePhaseTransformStateConfiguration.build(
            arguments(recursiveFrequency = 1f, recursiveMode = 1)
        )
        val tangent = kotlin.math.tan(Math.PI / 32_000.0)
        val denominator = 1.0 / tangent + 1.0
        val expectedA = 1.0 / denominator
        val expectedB = -((1.0 - 1.0 / tangent) / denominator)

        assertTrue(config.recursiveModeEnabled)
        assertEquals(expectedA, config.recursiveCoefficientA, 1e-15)
        assertEquals(expectedB, config.recursiveCoefficientB, 1e-15)
    }

    @Test
    fun createsMatchingHistoryRingAndRunsDirectInterpolation() {
        val config = S5MegpoidNativePhaseTransformStateConfiguration.build(arguments())
        val history = config.createHistoryBuffer()
        val frame = config.interpolatePhaseDifferences(
            phaseDifferencesRadians = FloatArray(config.fftSize) { 0.01f },
            currentFrequencyHz = 440f
        )

        assertEquals(config.phaseHistoryCapacity, history.capacity)
        assertFalse(frame.recursive)
        assertEquals(config.fftSize, frame.sampleCount)
        assertEquals(null, frame.copyRecursiveAccumulatorTrace())
        val window = config.copyFrameWindow()
        val weighted = frame.copyWeightedOutput()
        assertEquals(0f, weighted.first(), 0f)
        assertEquals(0f, weighted.last(), 0f)
        assertEquals(0f, window.first(), 0f)
        assertEquals(0f, window.last(), 0f)
    }

    @Test
    fun runsRecursiveInterpolationWithConstructorDerivedCoefficients() {
        val config = S5MegpoidNativePhaseTransformStateConfiguration.build(
            arguments(recursiveFrequency = 1f, recursiveMode = 1)
        )
        val frame = config.interpolatePhaseDifferences(
            phaseDifferencesRadians = FloatArray(config.fftSize) { 0.005f },
            currentFrequencyHz = 440f
        )

        assertTrue(frame.recursive)
        assertEquals(config.fftSize, frame.sampleCount)
        assertEquals(config.fftSize, frame.copyRawKernelWeights().size)
        assertEquals(config.fftSize, frame.copyRecursiveAccumulatorTrace()!!.size)
        assertTrue(frame.copyWeightedOutput().all { it.isFinite() })
    }

    @Test
    fun rejectsRecursiveModeWhenNativeModeSelectorIsNotOne() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePhaseTransformStateConfiguration.build(
                arguments(recursiveFrequency = 1f, recursiveMode = 0)
            )
        }
    }

    @Test
    fun rejectsInvalidMultiStateCountOrIndex() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePhaseTransformStateConfiguration.build(
                arguments(shapeCount = 1, nextStateIndex = 0)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePhaseTransformStateConfiguration.build(
                arguments(shapeCount = 4, nextStateIndex = 4)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePhaseTransformStateConfiguration.build(
                arguments(shapeCount = 0, nextStateIndex = 1)
            )
        }
    }

    @Test
    fun rejectsWindowFftMismatchAndInvalidRingGeometry() {
        val base = arguments()
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePhaseTransformStateConfiguration.build(
                base.copy(windowGeometry = 2048)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePhaseTransformStateConfiguration.build(
                base.copy(frameSampleCount = 2048)
            )
        }
    }
}
