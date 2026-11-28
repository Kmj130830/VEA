package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameStageSideInputNativeTransformTest {
    @Test
    fun transposesFeatureMajorNativeValuesIntoPaddedRowMajorDescriptors() {
        // Native type-4 source order: [feature][row].
        val sideInput = S5ApiFrameStageSideInput.fromNativeFeatureMajorNumericRows(
            featureMajorValues = doubleArrayOf(
                10.0, 20.0,
                30.0, 40.0,
                50.0, 60.0
            ),
            featureWidth = 3,
            rowCount = 2
        )

        assertEquals(3, sideInput.featureWidth)
        assertEquals(2, sideInput.rowCount)
        assertEquals(8, sideInput.rowStrideElements)

        val first = FloatArray(3)
        val second = FloatArray(3)
        sideInput.addTo(first, 0)
        sideInput.addTo(second, 1)

        assertArrayEquals(floatArrayOf(10f, 30f, 50f), first, 0f)
        assertArrayEquals(floatArrayOf(20f, 40f, 60f), second, 0f)
    }

    @Test
    fun handlesFeatureWidthsAlreadyAlignedToEight() {
        val sideInput = S5ApiFrameStageSideInput.fromNativeFeatureMajorNumericRows(
            featureMajorValues = DoubleArray(16) { index -> index.toDouble() },
            featureWidth = 8,
            rowCount = 2
        )
        assertEquals(8, sideInput.rowStrideElements)
        val row = FloatArray(8)
        sideInput.addTo(row, 1)
        assertArrayEquals(
            floatArrayOf(1f, 3f, 5f, 7f, 9f, 11f, 13f, 15f),
            row,
            0f
        )
    }

    @Test
    fun rejectsInvalidGeometryAndNonFiniteOrOverflowingValues() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSideInput.fromNativeFeatureMajorNumericRows(
                doubleArrayOf(1.0, 2.0),
                featureWidth = 0,
                rowCount = 2
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSideInput.fromNativeFeatureMajorNumericRows(
                doubleArrayOf(1.0, 2.0),
                featureWidth = 2,
                rowCount = 2
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSideInput.fromNativeFeatureMajorNumericRows(
                doubleArrayOf(1.0, Double.NaN),
                featureWidth = 1,
                rowCount = 2
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSideInput.fromNativeFeatureMajorNumericRows(
                doubleArrayOf(Double.MAX_VALUE),
                featureWidth = 1,
                rowCount = 1
            )
        }
    }

    @Test
    fun slicesContiguousStageRowsUsingTheNativeRowStride() {
        val source = S5ApiFrameStageSideInput.fromNativeFeatureMajorNumericRows(
            featureMajorValues = doubleArrayOf(
                10.0, 20.0, 30.0, 40.0,
                50.0, 60.0, 70.0, 80.0
            ),
            featureWidth = 2,
            rowCount = 4
        )
        val selected = source.sliceRows(startRow = 1, selectedRowCount = 2)

        assertEquals(2, selected.featureWidth)
        assertEquals(2, selected.rowCount)
        assertEquals(8, selected.rowStrideElements)

        val first = FloatArray(2)
        val second = FloatArray(2)
        selected.addTo(first, 0)
        selected.addTo(second, 1)
        assertArrayEquals(floatArrayOf(20f, 60f), first, 0f)
        assertArrayEquals(floatArrayOf(30f, 70f), second, 0f)
    }

    @Test
    fun rejectsSideInputSlicesOutsideTheSourceRange() {
        val source = S5ApiFrameStageSideInput.fromNativeFeatureMajorNumericRows(
            featureMajorValues = doubleArrayOf(1.0, 2.0, 3.0),
            featureWidth = 1,
            rowCount = 3
        )
        assertThrows(IllegalArgumentException::class.java) {
            source.sliceRows(startRow = 2, selectedRowCount = 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            source.sliceRows(startRow = 0, selectedRowCount = 0)
        }
    }

}
