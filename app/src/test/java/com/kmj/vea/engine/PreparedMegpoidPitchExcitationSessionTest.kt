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
        val prepared = PreparedMegpoidPitchExcitationSession(native)

        val first = prepared.process(pitchWindow(floatArrayOf(0f, 100f), 0L))
        val second = prepared.process(pitchWindow(floatArrayOf(200f), 2L))

        assertEquals(2, first.size)
        assertEquals(1, second.size)
        assertEquals(3L, prepared.processedFrameCount)
        assertEquals(3L, native.processedFrameCount)
        assertArrayEquals(native.copyHistoryOldestToNewest(), native.copyHistoryOldestToNewest(), 0f)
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
