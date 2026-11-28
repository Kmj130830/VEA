package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameSideInputAccumulatorTest {
    @Test
    fun addsSelectedRowUsingStrideAndIgnoresPadding() {
        val destination = floatArrayOf(1f, 2f, 3f)
        val source = floatArrayOf(
            10f, 20f, 30f, 999f,
            4f, 5f, 6f, 888f
        )

        S5ApiFrameSideInputAccumulator.addSelectedRow(
            destination = destination,
            sourceRows = source,
            rowIndex = 1,
            rowStrideElements = 4
        )

        assertArrayEquals(floatArrayOf(5f, 7f, 9f), destination, 0f)
    }

    @Test
    fun separatelySelectedSideInputsAccumulateIntoTheSameScratchVector() {
        val destination = FloatArray(2)
        val firstMatrix = floatArrayOf(1f, 2f, 3f, 4f)
        val secondMatrix = floatArrayOf(10f, 20f, 30f, 40f)

        S5ApiFrameSideInputAccumulator.addSelectedRow(
            destination, firstMatrix, rowIndex = 1, rowStrideElements = 2
        )
        S5ApiFrameSideInputAccumulator.addSelectedRow(
            destination, secondMatrix, rowIndex = 0, rowStrideElements = 2
        )

        assertArrayEquals(floatArrayOf(13f, 24f), destination, 0f)
    }

    @Test
    fun rejectsInvalidRowGeometryAndIndices() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameSideInputAccumulator.addSelectedRow(
                floatArrayOf(0f, 0f, 0f),
                floatArrayOf(1f, 2f, 3f),
                rowIndex = 0,
                rowStrideElements = 2
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameSideInputAccumulator.addSelectedRow(
                floatArrayOf(0f, 0f),
                floatArrayOf(1f, 2f, 3f),
                rowIndex = -1,
                rowStrideElements = 2
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameSideInputAccumulator.addSelectedRow(
                floatArrayOf(0f, 0f),
                floatArrayOf(1f, 2f, 3f),
                rowIndex = 1,
                rowStrideElements = 2
            )
        }
    }

    @Test
    fun rejectsNonFiniteRowsAndOverflowBeforeMutatingDestination() {
        val destination = floatArrayOf(1f, 2f)
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameSideInputAccumulator.addSelectedRow(
                destination,
                floatArrayOf(3f, Float.NaN),
                rowIndex = 0,
                rowStrideElements = 2
            )
        }
        assertArrayEquals(floatArrayOf(1f, 2f), destination, 0f)

        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameSideInputAccumulator.addSelectedRow(
                floatArrayOf(Float.MAX_VALUE, 1f),
                floatArrayOf(Float.MAX_VALUE, 2f),
                rowIndex = 0,
                rowStrideElements = 2
            )
        }
    }

    @Test
    fun rejectsEmptyVectorsAndNonFiniteDestination() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameSideInputAccumulator.addSelectedRow(
                FloatArray(0), floatArrayOf(1f), 0, 1
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameSideInputAccumulator.addSelectedRow(
                floatArrayOf(Float.POSITIVE_INFINITY),
                floatArrayOf(1f),
                0,
                1
            )
        }
    }
}
