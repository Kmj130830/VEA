package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativePerStatePhaseTransformSessionTest {
    private fun configuration(
        invertOddBins: Boolean = true,
        recursive: Boolean = false
    ) = S5MegpoidNativePhaseTransformStateConfiguration.build(
        S5MegpoidNativePhaseTransformConstructorArguments(
            frameSampleCount = 8,
            windowGeometry = 8,
            fftSize = 8,
            phaseScale = 32_000f,
            windowCoreLength = 8,
            invertOddComplexBins = invertOddBins,
            windowShapeMode = 0,
            interpolationShapeCount = 0,
            nextStateIndex = 0,
            recursiveFrequency = if (recursive) 1f else 0f,
            recursiveMode = if (recursive) 1 else 0
        )
    )

    @Test
    fun connectsHistoryInterpolationFftAndOneSidedSpectrumHandoff() {
        val config = configuration()
        val session = S5MegpoidNativePerStatePhaseTransformSession(config)
        val rawPhase = floatArrayOf(
            0.0f, 0.1f, 0.2f, 0.3f, 0.4f, 0.5f, 0.6f, 0.7f
        )

        // With one frame appended: frameOrdinal=1, lagBlocks=2 and
        // selector=2 select historyStart=0 and reference sample +fftSize/2.
        val result = session.processFrame(
            rawPhaseTrackRadians = rawPhase,
            currentFrequencyHz = 440f,
            selector = 2
        )

        assertEquals(8, result.historyAppend.frameSampleCount)
        assertEquals(8L, result.historyAppend.endCursorSamples)
        assertEquals(1L, session.processedFrameCount)
        assertEquals(8L, session.writeCursorSamples)
        assertEquals(0.4f, result.referencePhaseRadians, 1e-6f)
        assertTrue(result.referenceWasAvailable)
        assertEquals(8, result.validPhaseSampleCount)
        assertEquals(8, result.phaseDifferenceSampleCount)
        assertEquals(5, result.complexBinCount)
        assertEquals(10, result.spectrumFloatCount)
        assertTrue(result.oddBinSignsInverted)
        assertFalse(result.interpolatedFrame.recursive)
        assertTrue(result.copyInterleavedSpectrum().all { it.isFinite() })

        val expectedDifferences = FloatArray(8) { rawPhase[it] - rawPhase[4] }
        assertArrayEquals(expectedDifferences, result.copyPhaseDifferencesRadians(), 1e-6f)

        val expectedInterpolated = config.interpolatePhaseDifferences(
            phaseDifferencesRadians = expectedDifferences,
            currentFrequencyHz = 440f
        )
        val expectedFft = S5MegpoidForwardRealFft(8)
            .transform(expectedInterpolated.copyWeightedOutput())
        val expectedSpectrum = S5MegpoidNativeSpectrumHandoff.copyOneSidedSpectrum(
            fftScratchInterleaved = expectedFft,
            fftSize = 8,
            invertOddBinSigns = true
        )
        assertArrayEquals(
            expectedSpectrum.interleavedComplexValues,
            result.copyInterleavedSpectrum(),
            1e-6f
        )
    }

    private class ProbeForwardFft(
        override val fftSize: Int
    ) : S5MegpoidForwardRealFftKernel {
        override val binCount: Int = fftSize / 2 + 1
        var receivedFrame: FloatArray? = null

        override fun transform(realFrame: FloatArray): FloatArray {
            require(realFrame.size == fftSize)
            receivedFrame = realFrame.copyOf()
            return FloatArray(binCount * 2) { index -> (index + 1).toFloat() }
        }
    }

    @Test
    fun phaseSessionAcceptsAnInjectedForwardFftKernelWithoutChangingTheHandoff() {
        val config = configuration()
        val probe = ProbeForwardFft(config.fftSize)
        val session = S5MegpoidNativePerStatePhaseTransformSession(
            configuration = config,
            forwardFft = probe
        )
        val rawPhase = floatArrayOf(
            0.0f, 0.1f, 0.2f, 0.3f, 0.4f, 0.5f, 0.6f, 0.7f
        )

        val result = session.processFrame(
            rawPhaseTrackRadians = rawPhase,
            currentFrequencyHz = 440f,
            selector = 2
        )

        val expectedDifferences = FloatArray(8) { rawPhase[it] - rawPhase[4] }
        val expectedInput = config.interpolatePhaseDifferences(
            phaseDifferencesRadians = expectedDifferences,
            currentFrequencyHz = 440f
        ).copyWeightedOutput()
        assertArrayEquals(expectedInput, probe.receivedFrame!!, 0f)

        val fakeFftOutput = FloatArray(10) { index -> (index + 1).toFloat() }
        val expectedSpectrum = S5MegpoidNativeSpectrumHandoff.copyOneSidedSpectrum(
            fftScratchInterleaved = fakeFftOutput,
            fftSize = 8,
            invertOddBinSigns = true
        )
        assertArrayEquals(
            expectedSpectrum.interleavedComplexValues,
            result.copyInterleavedSpectrum(),
            0f
        )
    }

    @Test
    fun supportsTheRecoveredRecursiveInterpolationState() {
        val config = configuration(recursive = true)
        val session = S5MegpoidNativePerStatePhaseTransformSession(config)
        val result = session.processFrame(
            rawPhaseTrackRadians = FloatArray(8) { it * 0.025f },
            currentFrequencyHz = 330f,
            selector = 2
        )

        assertTrue(result.interpolatedFrame.recursive)
        assertEquals(8, result.interpolatedFrame.copyRawKernelWeights().size)
        assertEquals(8, result.interpolatedFrame.copyRecursiveAccumulatorTrace()!!.size)
        assertEquals(5, result.complexBinCount)
        assertTrue(result.copyInterleavedSpectrum().all { it.isFinite() })
    }

    @Test
    fun keepsTheSelectorExplicitAcrossMultipleFrames() {
        val session = S5MegpoidNativePerStatePhaseTransformSession(configuration())
        val first = session.processFrame(
            rawPhaseTrackRadians = FloatArray(8) { it * 0.01f },
            currentFrequencyHz = 440f,
            selector = 2
        )
        val second = session.processFrame(
            rawPhaseTrackRadians = FloatArray(8) { 0.08f + it * 0.01f },
            currentFrequencyHz = 445f,
            selector = 2
        )

        assertEquals(0L, first.historyAppend.startCursorSamples)
        assertEquals(8L, first.historyAppend.endCursorSamples)
        assertEquals(8L, second.historyAppend.startCursorSamples)
        assertEquals(16L, second.historyAppend.endCursorSamples)
        assertEquals(2L, session.processedFrameCount)
    }

    @Test
    fun rejectsInvalidInputBeforeAdvancingHistory() {
        val session = S5MegpoidNativePerStatePhaseTransformSession(configuration())

        assertThrows(IllegalArgumentException::class.java) {
            session.processFrame(
                rawPhaseTrackRadians = FloatArray(7),
                currentFrequencyHz = 440f,
                selector = 2
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            session.processFrame(
                rawPhaseTrackRadians = FloatArray(8).also { it[3] = Float.NaN },
                currentFrequencyHz = 440f,
                selector = 2
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            session.processFrame(
                rawPhaseTrackRadians = FloatArray(8),
                currentFrequencyHz = Float.NaN,
                selector = 2
            )
        }

        assertEquals(0L, session.writeCursorSamples)
        assertEquals(0L, session.processedFrameCount)
    }

    @Test
    fun resetStartsANewPhaseHistorySequence() {
        val session = S5MegpoidNativePerStatePhaseTransformSession(configuration())
        session.processFrame(
            rawPhaseTrackRadians = FloatArray(8) { it * 0.01f },
            currentFrequencyHz = 440f,
            selector = 2
        )

        session.reset()

        assertEquals(0L, session.writeCursorSamples)
        assertEquals(0L, session.processedFrameCount)

        val result = session.processFrame(
            rawPhaseTrackRadians = FloatArray(8) { it * 0.02f },
            currentFrequencyHz = 440f,
            selector = 2
        )
        assertEquals(8L, result.historyAppend.endCursorSamples)
    }
}
