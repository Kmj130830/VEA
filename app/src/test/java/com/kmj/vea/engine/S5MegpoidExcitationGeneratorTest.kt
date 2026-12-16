package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidExcitationGeneratorTest {
    @Test
    fun zeroF0WithZeroNoiseProducesSilenceAndRetainsFrameState() {
        val generator = S5MegpoidExcitationGenerator(
            phaseScale = 32_000f,
            periodScale = 32_000f,
            sineDenominatorThreshold = 0.1f,
            wrapPhase = true,
            gaussianNoise = { 0f }
        )

        val output = generator.generate(16, 0f, 0f, 0.1f)

        assertTrue(output.all { it == 0f })
        assertEquals(0f, generator.phaseForTesting, 0f)
    }

    @Test
    fun noiseGainIsInterpolatedAcrossTheFrame() {
        val generator = S5MegpoidExcitationGenerator(
            phaseScale = 32_000f,
            periodScale = 32_000f,
            sineDenominatorThreshold = 0.1f,
            wrapPhase = true,
            gaussianNoise = { 1f }
        )

        val output = generator.generate(4, 0f, 0.8f, 0f)

        assertEquals(0f, output[0], 0f)
        assertEquals(0.2f, output[1], 1e-6f)
        assertEquals(0.4f, output[2], 1e-6f)
        assertEquals(0.6f, output[3], 1e-6f)
    }

    @Test
    fun generateFrameReturnsTheCumulativePerSamplePhaseTrajectory() {
        val generator = S5MegpoidExcitationGenerator(
            phaseScale = 32_000f,
            periodScale = 32_000f,
            sineDenominatorThreshold = 0.1f,
            wrapPhase = false,
            gaussianNoise = { 0f }
        )

        val frame = generator.generateFrame(
            sampleCount = 4,
            targetF0 = 1_000f,
            targetNoiseGain = 0f,
            targetHarmonicGain = 0.1f
        )

        val phaseUnit = S5MegpoidExcitationGenerator.TWO_PI / 32_000f
        assertArrayEquals(
            floatArrayOf(
                0f,
                250f * phaseUnit,
                750f * phaseUnit,
                1_500f * phaseUnit
            ),
            frame.phaseTrajectorySamples,
            1e-6f
        )
        assertEquals(4, frame.excitationSamples.size)
        assertEquals(frame.phaseTrajectorySamples.last(), generator.phaseForTesting, 1e-6f)
    }

    @Test
    fun phaseAccumulatesContinuouslyAcrossFrames() {
        val generator = S5MegpoidExcitationGenerator(
            phaseScale = 32_000f,
            periodScale = 32_000f,
            sineDenominatorThreshold = 0.1f,
            wrapPhase = false,
            gaussianNoise = { 0f }
        )

        generator.generate(4, 1_000f, 0f, 0f)
        generator.generate(4, 1_000f, 0f, 0f)

        val expectedPhase = 5_500f * (S5MegpoidExcitationGenerator.TWO_PI / 32_000f)
        assertEquals(expectedPhase, generator.phaseForTesting, 1e-5f)
    }

    @Test
    fun gaussianSamplerCachesTheSecondPolarSample() {
        val values = ArrayDeque(listOf(0.5f, 0.25f))
        var calls = 0
        val sampler = S5MegpoidGaussianNoise {
            calls++
            values.removeFirst()
        }

        val first = sampler.nextSample()
        val second = sampler.nextSample()

        assertEquals(2, calls)
        assertTrue(first.isFinite())
        assertTrue(second.isFinite())
        assertTrue(first != second)
    }
    @Test
    fun recoveredFactoryConsumesNativeInitialPhaseBeforeGaussianStream() {
        val referenceRandom = S5MegpoidNativeMersenneTwister(42)
        val expectedInitialPhase =
            referenceRandom.nextUniformUnitInterval() *
                S5MegpoidExcitationGenerator.TWO_PI
        val referenceNoise = S5MegpoidGaussianNoise(referenceRandom::nextUniformMinusOneToOne)
        referenceNoise.nextSample()
        val expectedSecondGaussian = referenceNoise.nextSample()

        val generator = S5MegpoidExcitationGenerator.withRecoveredRandomSource(
            phaseScale = 32_000f,
            periodScale = 16_000f,
            sineDenominatorThreshold = 1e-6f,
            wrapPhase = true,
            randomSeed = 42,
            randomizeInitialPhase = true
        )

        assertEquals(expectedInitialPhase, generator.phaseForTesting, 0f)
        val output = generator.generate(
            sampleCount = 2,
            targetF0 = 0f,
            targetNoiseGain = 1f,
            targetHarmonicGain = 0f
        )
        assertEquals(expectedSecondGaussian * 0.5f, output[1], 1e-6f)
    }

    @Test
    fun normalNativeSetupKeepsZeroInitialPhaseWithoutSkippingTheFirstMtValue() {
        val referenceRandom = S5MegpoidNativeMersenneTwister(42)
        val referenceNoise = S5MegpoidGaussianNoise(referenceRandom::nextUniformMinusOneToOne)
        referenceNoise.nextSample()
        val expectedSecondGaussian = referenceNoise.nextSample()

        val generator = S5MegpoidExcitationGenerator.withRecoveredRandomSource(
            phaseScale = 32_000f,
            periodScale = 16_000f,
            sineDenominatorThreshold = 1e-6f,
            wrapPhase = true,
            randomSeed = 42
        )

        assertEquals(0f, generator.phaseForTesting, 0f)
        val output = generator.generate(
            sampleCount = 2,
            targetF0 = 0f,
            targetNoiseGain = 1f,
            targetHarmonicGain = 0f
        )
        assertEquals(expectedSecondGaussian * 0.5f, output[1], 1e-6f)
    }


    @Test
    fun rejectsNonFiniteFrameInputsWithoutAdvancingGeneratorState() {
        var noiseCalls = 0
        val generator = S5MegpoidExcitationGenerator(
            phaseScale = 32_000f,
            periodScale = 16_000f,
            sineDenominatorThreshold = 1e-6f,
            wrapPhase = true,
            gaussianNoise = {
                noiseCalls++
                0.25f
            }
        )

        assertThrows(IllegalArgumentException::class.java) {
            generator.generateFrame(
                sampleCount = 4,
                targetF0 = Float.NaN,
                targetNoiseGain = 0.1f,
                targetHarmonicGain = 0.1f
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            generator.generateFrame(
                sampleCount = 4,
                targetF0 = 220f,
                targetNoiseGain = Float.POSITIVE_INFINITY,
                targetHarmonicGain = 0.1f
            )
        }

        assertEquals(0, noiseCalls)
        assertEquals(0f, generator.phaseForTesting, 0f)
    }

    @Test
    fun rejectsNonFiniteGaussianOutputWithoutCommittingFrameState() {
        val generator = S5MegpoidExcitationGenerator(
            phaseScale = 32_000f,
            periodScale = 16_000f,
            sineDenominatorThreshold = 1e-6f,
            wrapPhase = true,
            gaussianNoise = { Float.NaN }
        )

        assertThrows(IllegalArgumentException::class.java) {
            generator.generateFrame(
                sampleCount = 4,
                targetF0 = 220f,
                targetNoiseGain = 0.1f,
                targetHarmonicGain = 0.1f
            )
        }

        assertEquals(0f, generator.phaseForTesting, 0f)
    }

}
