package com.kmj.vea.engine

import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidSineSegmentClassifierTest {
    @Test
    fun rejectsRangesOutsideTheNativeSpanWindow() {
        val source = FloatArray(200) { 100f }
        val tooShort = S5MegpoidSineSegmentClassifier.classify(source, 0, 8)
        val tooLong = S5MegpoidSineSegmentClassifier.classify(source, 0, 145)

        assertFalse(tooShort.accepted)
        assertEquals(8, tooShort.frameSpan)
        assertEquals(0f, tooShort.amplitudeRatio, 0f)
        assertEquals(0, tooShort.referenceOrResidualSamples.size)

        assertFalse(tooLong.accepted)
        assertEquals(145, tooLong.frameSpan)
        assertEquals(0f, tooLong.amplitudeRatio, 0f)
        assertEquals(0, tooLong.referenceOrResidualSamples.size)
    }

    @Test
    fun pureSineInputProducesNearZeroInteriorResiduals() {
        val source = FloatArray(12) { index ->
            if (index in 1..10) {
                100f * sin((index - 1).toDouble() * 2.0 * Math.PI / 9.0).toFloat()
            } else {
                -999f
            }
        }

        val result = S5MegpoidSineSegmentClassifier.classify(
            source = source,
            startFrame = 1,
            endFrame = 10
        )

        assertTrue(result.accepted)
        assertEquals(9, result.frameSpan)
        assertEquals(100f, result.amplitudeRatio, 1e-4f)
        assertEquals(10, result.referenceOrResidualSamples.size)
        assertEquals(0f, result.referenceOrResidualSamples.first(), 0f)
        assertEquals(0f, result.referenceOrResidualSamples.last(), 1e-6f)
        for (index in 1 until result.referenceOrResidualSamples.lastIndex) {
            assertEquals(0f, result.referenceOrResidualSamples[index], 2e-6f)
        }
    }

    @Test
    fun ratiosOutsideTheNativeSixToSixHundredRangeKeepTheSineReference() {
        val span = 9
        val low = FloatArray(span + 1) { index ->
            3f * sin(index.toDouble() * 2.0 * Math.PI / span).toFloat()
        }
        val high = FloatArray(span + 1) { index ->
            700f * sin(index.toDouble() * 2.0 * Math.PI / span).toFloat()
        }

        val lowResult = S5MegpoidSineSegmentClassifier.classify(low, 0, span)
        val highResult = S5MegpoidSineSegmentClassifier.classify(high, 0, span)

        assertFalse(lowResult.accepted)
        assertEquals(3f, lowResult.amplitudeRatio, 1e-5f)
        assertFalse(highResult.accepted)
        assertEquals(700f, highResult.amplitudeRatio, 1e-3f)

        val expectedSine = FloatArray(span + 1) { index ->
            sin(index.toDouble() * 2.0 * Math.PI / span).toFloat()
        }
        assertArrayEquals(expectedSine, lowResult.referenceOrResidualSamples, 1e-7f)
        assertArrayEquals(expectedSine, highResult.referenceOrResidualSamples, 1e-7f)
    }

    @Test
    fun nanResidualsFollowTheNativeFalseLessThanComparisonBranch() {
        val source = FloatArray(10) { 1f }
        source[4] = Float.NaN

        val result = S5MegpoidSineSegmentClassifier.classify(source, 0, 9)

        assertFalse(result.accepted)
        assertTrue(result.amplitudeRatio.isNaN())
        assertTrue(result.referenceOrResidualSamples[4].isNaN())
    }

    @Test
    fun rejectsInvalidInclusiveRangeGeometry() {
        val source = FloatArray(10)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidSineSegmentClassifier.classify(source, -1, 8)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidSineSegmentClassifier.classify(source, 5, 4)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidSineSegmentClassifier.classify(source, 0, 10)
        }
    }
}
