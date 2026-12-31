package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidVsmActivationLaneFilterTest {
    @Test
    fun createsThirtyOneNormalizedMonotonicallyRisingNativeCosineWeights() {
        val weights =
            S5MegpoidVsmActivationLaneFilterReference.normalizedNativeCosineWindowWeights()

        assertEquals(31, weights.size)
        assertEquals(1f, weights.sum(), 1.0e-6f)
        assertTrue(weights.all { it > 0f && it.isFinite() })
        assertTrue(weights.first() < weights.last())
        for (index in 0 until weights.lastIndex) {
            assertTrue(weights[index] <= weights[index + 1])
        }
        assertEquals(0.004778973f, weights.first(), 1.0e-7f)
        assertEquals(0.059737157f, weights.last(), 1.0e-6f)
    }

    @Test
    fun fillsSecondLaneFromFirstWhilePreservingHeaderAndSourceLane() {
        val stride = 9
        val rows = floatArrayOf(
            0f, 1f, 2f, 3f, 4f, 5f, 6f, 10f, 91f,
            100f, 101f, 102f, 103f, 104f, 105f, 106f, 20f, 92f
        )

        S5MegpoidVsmActivationLaneFilterReference.fillSecondLaneFromFirstInPlace(
            backingRows = rows,
            frameCount = 2,
            rowStride = stride,
            laneWidth = 1
        )

        assertEquals(17.597767f, rows[8], 1.0e-3f)
        assertEquals(17.920347f, rows[stride + 8], 1.0e-3f)

        assertArrayEquals(
            floatArrayOf(0f, 1f, 2f, 3f, 4f, 5f, 6f, 10f),
            floatArrayOf(rows[0], rows[1], rows[2], rows[3], rows[4], rows[5], rows[6], rows[7]),
            0f
        )
        assertArrayEquals(
            floatArrayOf(100f, 101f, 102f, 103f, 104f, 105f, 106f, 20f),
            floatArrayOf(rows[9], rows[10], rows[11], rows[12], rows[13], rows[14], rows[15], rows[16]),
            0f
        )
    }

    @Test
    fun singleFrameCopiesSourceLaneIntoSecondLaneThroughNormalizedWindow() {
        val row = floatArrayOf(
            0f, 0f, 0f, 0f, 0f, 0f, 0f,
            5f,
            77f
        )

        S5MegpoidVsmActivationLaneFilterReference.fillSecondLaneFromFirstInPlace(
            backingRows = row,
            frameCount = 1,
            rowStride = row.size,
            laneWidth = 1
        )

        assertEquals(5f, row[7], 0f)
        assertEquals(5f, row[8], 1.0e-6f)
    }

    @Test
    fun acceptsEmptyFrameRangeWithoutMutatingTheBuffer() {
        val rows = floatArrayOf(1f, 2f, 3f)
        S5MegpoidVsmActivationLaneFilterReference.fillSecondLaneFromFirstInPlace(
            backingRows = rows,
            frameCount = 0,
            rowStride = 9,
            laneWidth = 1
        )
        assertArrayEquals(floatArrayOf(1f, 2f, 3f), rows, 0f)
    }

    @Test
    fun rejectsInsufficientBackingStorageAndInvalidTwoLaneGeometry() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidVsmActivationLaneFilterReference.fillSecondLaneFromFirstInPlace(
                backingRows = FloatArray(17),
                frameCount = 2,
                rowStride = 9,
                laneWidth = 1
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidVsmActivationLaneFilterReference.fillSecondLaneFromFirstInPlace(
                backingRows = FloatArray(18),
                frameCount = 2,
                rowStride = 8,
                laneWidth = 1
            )
        }
    }
}
