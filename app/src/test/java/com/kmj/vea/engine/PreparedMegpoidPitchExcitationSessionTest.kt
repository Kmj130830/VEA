package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PreparedMegpoidPitchExcitationSessionTest {
    private fun nativeSession() = S5MegpoidForwardExcitationSession(
        excitationGenerator = S5MegpoidExcitationGenerator(
            phaseScale = 32_000f,
            periodScale = 32_000f,
            sineDenominatorThreshold = 1.0e-6f,
            wrapPhase = true,
            gaussianNoise = { 0.5f }
        ),
        fftSize = 8,
        hopSamples = 3,
        frameWindow = FloatArray(8) { 1f },
        nativeHistoryAlignment = true
    )

    private fun pitchWindow(pitches: FloatArray, startFrame: Long) =
        VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 69,
            directPitchCentsByWindowFrame = pitches,
            windowStartFrameIndex = startFrame,
            providerPitchContributionCentsByFrame = FloatArray(0)
        )

    @Test
    fun consecutivePitchWindowsShareOneNativeExcitationHistory() {
        val native = nativeSession()
        val reference = nativeSession()
        val prepared = PreparedMegpoidPitchExcitationSession(native)
        val firstWindow = pitchWindow(floatArrayOf(0f, 100f), 0L)
        val secondWindow = pitchWindow(floatArrayOf(200f), 2L)

        val first = prepared.process(firstWindow)
        val second = prepared.process(secondWindow)
        val expected = reference.processNativeProviderFramesFromComposedPitch(firstWindow) +
            reference.processNativeProviderFramesFromComposedPitch(secondWindow)

        assertEquals(2, first.size)
        assertEquals(1, second.size)
        assertEquals(3, expected.size)
        assertEquals(3L, prepared.processedFrameCount)
        assertEquals(3L, native.processedFrameCount)
        val actual = first + second
        for (index in actual.indices) {
            assertArrayEquals(
                expected[index].phaseTrajectorySamples,
                actual[index].phaseTrajectorySamples,
                0f
            )
            assertArrayEquals(
                expected[index].providerExcitationSamples,
                actual[index].providerExcitationSamples,
                0f
            )
            assertArrayEquals(
                expected[index].interleavedSpectrum!!,
                actual[index].interleavedSpectrum!!,
                0f
            )
        }
        assertArrayEquals(
            reference.copyHistoryOldestToNewest(),
            native.copyHistoryOldestToNewest(),
            0f
        )
    }

    @Test
    fun resetStartsANewUtteranceAndClearsFrameCount() {
        val native = nativeSession()
        val prepared = PreparedMegpoidPitchExcitationSession(native)

        prepared.process(pitchWindow(floatArrayOf(0f, 100f), 0L))
        assertEquals(2L, prepared.processedFrameCount)

        prepared.reset()

        assertEquals(0L, prepared.processedFrameCount)
        assertArrayEquals(FloatArray(8), native.copyHistoryOldestToNewest(), 0f)
    }
}
