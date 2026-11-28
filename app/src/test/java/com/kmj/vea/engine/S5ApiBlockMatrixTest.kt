package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiBlockMatrixTest {
    @Test
    fun roundsNativeTailWidthsTo32_64Or96Rows() {
        val tail32 = S5ApiBlockMatrixLayout.fromNativeDimensions(97, 3)
        assertEquals(2, tail32.blockCount)
        assertEquals(96, tail32.lastBlockBaseRow)
        assertEquals(32, tail32.lastBlockWidth)
        assertEquals(384, tail32.allocatedElements)

        val tail64 = S5ApiBlockMatrixLayout.fromNativeDimensions(129, 3)
        assertEquals(2, tail64.blockCount)
        assertEquals(64, tail64.lastBlockWidth)
        assertEquals(480, tail64.allocatedElements)

        val tail96 = S5ApiBlockMatrixLayout.fromNativeDimensions(161, 3)
        assertEquals(2, tail96.blockCount)
        assertEquals(96, tail96.lastBlockWidth)
        assertEquals(576, tail96.allocatedElements)
    }

    @Test
    fun exactMultiplesOf96KeepAFullWidthFinalBlock() {
        val one = S5ApiBlockMatrixLayout.fromNativeDimensions(96, 2)
        assertEquals(1, one.blockCount)
        assertEquals(96, one.lastBlockWidth)
        assertEquals(192, one.allocatedElements)

        val two = S5ApiBlockMatrixLayout.fromNativeDimensions(192, 2)
        assertEquals(2, two.blockCount)
        assertEquals(96, two.lastBlockBaseRow)
        assertEquals(96, two.lastBlockWidth)
        assertEquals(384, two.allocatedElements)
    }

    @Test
    fun computesNativeBlockColumnOffsetsForPartialFinalBlock() {
        val layout = S5ApiBlockMatrixLayout.fromNativeDimensions(129, 2)
        assertEquals(0, layout.elementOffset(0, 0))
        assertEquals(96, layout.elementOffset(0, 1))
        assertEquals(95, layout.elementOffset(95, 0))
        assertEquals(191, layout.elementOffset(95, 1))
        assertEquals(192, layout.elementOffset(96, 0))
        assertEquals(256, layout.elementOffset(96, 1))
        assertEquals(224, layout.elementOffset(128, 0))
        assertEquals(288, layout.elementOffset(128, 1))
    }

    @Test
    fun storesFloat32ValuesInNativeBlockedOrderAndAppliesExplicitMapper() {
        val matrix = S5ApiBlockMatrix32(rowCount = 97, columnCount = 2)
        matrix.setValue(0, 0, 1.25f)
        matrix.setValue(95, 1, 2.5f)
        matrix.setMappedValue(
            rowIndex = 96,
            columnIndex = 1,
            value = 4f,
            mapper = S5ApiBlockMatrixFloat32Mapper { it * 0.5f }
        )

        assertEquals(1.25f, matrix.valueAt(0, 0), 0f)
        assertEquals(2.5f, matrix.valueAt(95, 1), 0f)
        assertEquals(2f, matrix.valueAt(96, 1), 0f)
        val storage = matrix.copyStorage()
        assertEquals(1.25f, storage[0], 0f)
        assertEquals(2.5f, storage[191], 0f)
        assertEquals(2f, storage[224], 0f)
    }

    @Test
    fun storesRaw16BitsAndRequiresAnExplicitFloatEncoder() {
        val matrix = S5ApiBlockMatrix16(rowCount = 97, columnCount = 2)
        matrix.setRawBits(96, 1, 0x3555.toShort())
        matrix.setMappedValue(
            rowIndex = 0,
            columnIndex = 1,
            value = 3.5f,
            encoder = S5ApiBlockMatrixFloat16Encoder { value ->
                (value * 16f).toInt().toShort()
            }
        )

        assertEquals(0x3555.toShort(), matrix.rawBitsAt(96, 1))
        assertEquals(56.toShort(), matrix.rawBitsAt(0, 1))
        assertEquals(0x3555.toShort(), matrix.copyStorage()[224])
    }

    @Test
    fun rejectsInvalidDimensionsIndicesAndNonFiniteValues() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixLayout.fromNativeDimensions(0, 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixLayout.fromNativeDimensions(2, 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixLayout.fromNativeDimensions(Int.MAX_VALUE, 2)
        }

        val matrix = S5ApiBlockMatrix32(rowCount = 2, columnCount = 2)
        assertThrows(IllegalArgumentException::class.java) {
            matrix.setValue(2, 0, 1f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            matrix.setValue(0, -1, 1f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            matrix.setValue(0, 0, Float.NaN)
        }
    }
}
