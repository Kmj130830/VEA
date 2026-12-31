package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidVsmActivationLaneFilterTest {
    @Test
    fun createsAThirtyOneTapNormalizedSymmetricHammingWindow() {
        val weights = S5MegpoidVsmActivationLaneFilterReference.normalizedHammingWeights()

        assertEquals(31, weights.size)
        assertEquals(1f, weights.sum(), 1.0e-6f)
        for (index in 0 until weights.size / 2) {
            assertEquals(weights[index], weights[weights.lastIndex - index], 1.0e-7f)
        }
        assertTrue(weights.all { it > 0f && it.isFinite() })
    }

    @Test
    fun filtersFirstLaneInPlaceInAscendingRowOrderAndPreservesHeaderAndSecondLane() {
        val stride = 9
        val rows = floatArrayOf(
            0f, 1f, 2f, 3f, 4f, 5f, 6f, 10f, 91f,
            100f, 101f, 102f, 103f, 104f, 105f, 106f, 20f, 92f
        )

        S5MegpoidVsmActivationLaneFilterReference.filterFirstLaneInPlace(
            backingRows = rows,
            frameCount = 2,
            rowStride = stride,
            laneWidth = 1
        )

        // Row 0 is zeroed before taps are read, so only source row 1's
        // taps 16..30 contribute. Row 1 then consumes the already filtered
        // row 0 through taps 0..14, proving the native ascending in-place order.
        assertEquals(15.1955f, rows[7], 1.0e-3f)
        assertEquals(3.1601f, rows[stride + 7], 1.0e-3f)

        assertArrayEquals(
            floatArrayOf(0f, 1f, 2f, 3f, 4f, 5f, 6f, 91f),
            floatArrayOf(rows[0], rows[1], rows[2], rows[3], rows[4], rows[5], rows[6], rows[8]),
            0f
        )
        assertArrayEquals(
            floatArrayOf(100f, 101f, 102f, 103f, 104f, 105f, 106f, 92f),
            floatArrayOf(rows[9], rows[10], rows[11], rows[12], rows[13], rows[14], rows[15], rows[17]),
            0f
        )
    }

    @Test
    fun clearsTheOnlyRowBeforeReadingItsOwnClampedTaps() {
        val row = floatArrayOf(
            0f, 0f, 0f, 0f, 0f, 0f, 0f,
            5f,
            77f
        )

        S5MegpoidVsmActivationLaneFilterReference.filterFirstLaneInPlace(
            backingRows = row,
            frameCount = 1,
            rowStride = row.size,
            laneWidth = 1
        )

        assertEquals(0f, row[7], 0f)
        assertEquals(77f, row[8], 0f)
    }

    @Test
    fun acceptsEmptyFrameRangeWithoutMutatingTheBuffer() {
        val rows = floatArrayOf(1f, 2f, 3f)
        S5MegpoidVsmActivationLaneFilterReference.filterFirstLaneInPlace(
            backingRows = rows,
            frameCount = 0,
            rowStride = 9,
            laneWidth = 2
        )
        assertArrayEquals(floatArrayOf(1f, 2f, 3f), rows, 0f)
    }

    @Test
    fun rejectsInsufficientBackingStorageAndInvalidRowGeometry() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidVsmActivationLaneFilterReference.filterFirstLaneInPlace(
                backingRows = FloatArray(17),
                frameCount = 2,
                rowStride = 9,
                laneWidth = 1
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidVsmActivationLaneFilterReference.filterFirstLaneInPlace(
                backingRows = FloatArray(18),
                frameCount = 2,
                rowStride = 7,
                laneWidth = 1
            )
        }
    }
}
