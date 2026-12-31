package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeWaveformFrameClearerTest {
    @Test
    fun clearsExactlyTheNativeFrameRange() {
        val frame = floatArrayOf(1f, -2f, 3f, 4f, 5f, 6f)

        S5MegpoidNativeWaveformFrameClearer.clearZeroInPlace(frame, frameSampleCount = 4)

        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f, 5f, 6f), frame, 0f)
    }

    @Test
    fun zeroLengthClearDoesNotChangeTheBuffer() {
        val frame = floatArrayOf(1f, 2f)
        S5MegpoidNativeWaveformFrameClearer.clearZeroInPlace(frame, frameSampleCount = 0)
        assertArrayEquals(floatArrayOf(1f, 2f), frame, 0f)
    }

    @Test
    fun clearingEntireBufferMatchesNativeMemsetRange() {
        val frame = floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, -0.0f)
        S5MegpoidNativeWaveformFrameClearer.clearZeroInPlace(frame, frameSampleCount = 3)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), frame, 0f)
    }

    @Test
    fun rejectsInvalidClearRange() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeWaveformFrameClearer.clearZeroInPlace(floatArrayOf(1f), -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeWaveformFrameClearer.clearZeroInPlace(floatArrayOf(1f), 2)
        }
    }
}
