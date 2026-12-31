package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeInverseFftFrameNormalizerTest {
    @Test
    fun normalizesExactlyFftSizeSamplesInPlace() {
        val frame = floatArrayOf(8f, -4f, 2f, 6f, 100f, 200f)

        S5MegpoidNativeInverseFftFrameNormalizer.normalizeInPlace(frame, fftSize = 4)

        assertArrayEquals(floatArrayOf(2f, -1f, 0.5f, 1.5f, 100f, 200f), frame, 0f)
    }

    @Test
    fun normalizedCopyLeavesSourceAndTailUnchanged() {
        val source = floatArrayOf(3f, 6f, 9f, 12f, -7f)
        val normalized = S5MegpoidNativeInverseFftFrameNormalizer.normalizedCopy(
            timeDomainFrame = source,
            fftSize = 3
        )

        assertArrayEquals(floatArrayOf(1f, 2f, 3f, 12f, -7f), normalized, 0f)
        assertArrayEquals(floatArrayOf(3f, 6f, 9f, 12f, -7f), source, 0f)
    }

    @Test
    fun allowsNonFiniteSamplesToPropagateLikeNativeFloatDivision() {
        val frame = floatArrayOf(Float.POSITIVE_INFINITY, Float.NaN, -0.0f)
        S5MegpoidNativeInverseFftFrameNormalizer.normalizeInPlace(frame, fftSize = 3)

        assertEquals(Float.POSITIVE_INFINITY, frame[0], 0f)
        assertEquals(true, frame[1].isNaN())
        assertEquals((-0.0f).toRawBits(), frame[2].toRawBits())
    }

    @Test
    fun rejectsInvalidFftGeometry() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeInverseFftFrameNormalizer.normalizeInPlace(floatArrayOf(1f), fftSize = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeInverseFftFrameNormalizer.normalizeInPlace(floatArrayOf(1f), fftSize = 2)
        }
    }
}
