package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftSmallButterflyTest {
    @Test
    fun fourSizeBranchMatchesBothNativeDirections() {
        val negative = floatArrayOf(1f, 2f, 3f, 4f)
        val positive = negative.copyOf()

        S5MegpoidNativeFftSmallButterfly.transformInPlace(
            negative, 4, S5MegpoidNativeFftDirection.NEGATIVE
        )
        S5MegpoidNativeFftSmallButterfly.transformInPlace(
            positive, 4, S5MegpoidNativeFftDirection.POSITIVE
        )

        val expected = floatArrayOf(4f, 6f, -2f, -2f)
        assertArrayEquals(expected, negative, 0f)
        assertArrayEquals(expected, positive, 0f)
    }

    @Test
    fun eightSizeNegativeDirectionMatchesNativeOutputOrder() {
        val work = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f)

        S5MegpoidNativeFftSmallButterfly.transformInPlace(
            work, 8, S5MegpoidNativeFftDirection.NEGATIVE
        )

        assertArrayEquals(
            floatArrayOf(16f, 20f, -8f, 0f, -4f, -4f, 0f, -8f),
            work,
            0f
        )
    }

    @Test
    fun eightSizePositiveDirectionMatchesNativeOutputOrder() {
        val work = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f)

        S5MegpoidNativeFftSmallButterfly.transformInPlace(
            work, 8, S5MegpoidNativeFftDirection.POSITIVE
        )

        assertArrayEquals(
            floatArrayOf(16f, 20f, 0f, -8f, -4f, -4f, -8f, 0f),
            work,
            0f
        )
    }

    @Test
    fun leavesWorkBufferTailUntouched() {
        val work = floatArrayOf(1f, 2f, 3f, 4f, 91f, 92f)

        S5MegpoidNativeFftSmallButterfly.transformInPlace(
            work, 4, S5MegpoidNativeFftDirection.NEGATIVE
        )

        assertArrayEquals(floatArrayOf(4f, 6f, -2f, -2f, 91f, 92f), work, 0f)
    }

    @Test
    fun rejectsUnsupportedSizesAndShortBuffers() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftSmallButterfly.transformInPlace(
                FloatArray(8), 6, S5MegpoidNativeFftDirection.POSITIVE
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftSmallButterfly.transformInPlace(
                FloatArray(3), 4, S5MegpoidNativeFftDirection.NEGATIVE
            )
        }
    }
}
