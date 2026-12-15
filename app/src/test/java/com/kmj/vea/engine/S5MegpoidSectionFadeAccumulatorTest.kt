package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidSectionFadeAccumulatorTest {
    @Test
    fun finalSectionFactoryUsesTheRemainingPitchTrackFrameRange() {
        val fade = S5MegpoidSectionFadeAccumulator.forFinalSection(
            pitchFrameCount = 10,
            finalSectionStartFrame = 6
        )

        assertEquals(4, fade.remainingFrames)
        assertEquals(1.0f, fade.applyToEdgeEnvelope(1.0f), 0f)
        assertEquals(0.5625f, fade.applyToEdgeEnvelope(1.0f), 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun finalSectionFactoryRejectsAStartAtOrBeyondTheEnd() {
        S5MegpoidSectionFadeAccumulator.forFinalSection(
            pitchFrameCount = 10,
            finalSectionStartFrame = 10
        )
    }

    @Test
    fun appliesCurrentSquareBeforeFloat32Decrement() {
        val fade = S5MegpoidSectionFadeAccumulator(remainingFrameCount = 4)

        assertEquals(2.0f, fade.applyToEdgeEnvelope(2.0f), 0f)
        assertEquals(1.125f, fade.applyToEdgeEnvelope(2.0f), 0f)
        assertEquals(0.5f, fade.applyToEdgeEnvelope(2.0f), 0f)
        assertEquals(0.125f, fade.applyToEdgeEnvelope(2.0f), 0f)
        assertEquals(0, fade.remainingFrames)
    }

    @Test
    fun repeatsFloat32SubtractionInsteadOfRecomputingAnIndexedRamp() {
        val fade = S5MegpoidSectionFadeAccumulator(remainingFrameCount = 3)
        val step = 1.0f / 3.0f
        var expectedState = 1.0f

        repeat(3) {
            val expectedEnvelope = (expectedState * expectedState) * 1.0f
            assertEquals(expectedEnvelope, fade.applyToEdgeEnvelope(1.0f), 0f)
            expectedState = expectedState - step
        }

        assertEquals(0, fade.remainingFrames)
    }

    @Test
    fun oneFrameTailUsesOneBeforeThePostContributionDecrement() {
        val fade = S5MegpoidSectionFadeAccumulator(remainingFrameCount = 1)

        assertEquals(3.0f, fade.applyToEdgeEnvelope(3.0f), 0f)
        assertEquals(0, fade.remainingFrames)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsAnEmptyTailFadeRange() {
        S5MegpoidSectionFadeAccumulator(remainingFrameCount = 0)
    }

    @Test
    fun cannotConsumeMoreFramesThanTheNativeTailRange() {
        val fade = S5MegpoidSectionFadeAccumulator(remainingFrameCount = 1)
        fade.applyToEdgeEnvelope(1.0f)
        try {
            fade.applyToEdgeEnvelope(1.0f)
            throw AssertionError("Expected tail fade exhaustion to fail.")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("consumed"))
        }
    }
}
