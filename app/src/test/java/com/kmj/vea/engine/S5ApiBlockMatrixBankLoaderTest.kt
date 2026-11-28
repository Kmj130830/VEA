package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiBlockMatrixBankLoaderTest {
    @Test
    fun float32LoaderUsesNativeRowColumnMatrixFlatteningAndReverseBankOrder() {
        val bank = S5ApiBlockMatrixBank.fromNativeDoublePropertyFloat32(
            values = doubleArrayOf(
                10.0, 20.0,
                30.0, 40.0,
                50.0, 60.0,
                70.0, 80.0
            ),
            rowCount = 2,
            columnCount = 2,
            matrixCount = 2
        )

        assertEquals(2, bank.matrixCount)
        assertEquals(2, bank.rowCount)
        assertEquals(2, bank.columnCount)
        assertEquals(20f, bank.float32Matrix(0).valueAt(0, 0), 0f)
        assertEquals(10f, bank.float32Matrix(1).valueAt(0, 0), 0f)
        assertEquals(40f, bank.float32Matrix(0).valueAt(0, 1), 0f)
        assertEquals(30f, bank.float32Matrix(1).valueAt(0, 1), 0f)
        assertEquals(60f, bank.float32Matrix(0).valueAt(1, 0), 0f)
        assertEquals(50f, bank.float32Matrix(1).valueAt(1, 0), 0f)
        assertEquals(80f, bank.float32Matrix(0).valueAt(1, 1), 0f)
        assertEquals(70f, bank.float32Matrix(1).valueAt(1, 1), 0f)
    }

    @Test
    fun float16LoaderUsesInjectedContextConversionForEveryReversedBankCell() {
        val seen = mutableListOf<Float>()
        val bank = S5ApiBlockMatrixBank.fromNativeDoublePropertyFloat16(
            values = doubleArrayOf(1.25, 2.5, 3.75, 5.0),
            rowCount = 1,
            columnCount = 2,
            matrixCount = 2,
            encoder = S5ApiBlockMatrixFloat16Encoder { value ->
                seen += value
                (value * 100f).toInt().toShort()
            }
        )

        assertEquals(2, bank.matrixCount)
        assertEquals(1.25f, S5ApiIeee754Half.toFloat(bank.float16Matrix(1).rawBitsAt(0, 0)), 0f)
        assertEquals(2.5f, S5ApiIeee754Half.toFloat(bank.float16Matrix(0).rawBitsAt(0, 0)), 0f)
        assertEquals(3.75f, S5ApiIeee754Half.toFloat(bank.float16Matrix(1).rawBitsAt(0, 1)), 0f)
        assertEquals(5f, S5ApiIeee754Half.toFloat(bank.float16Matrix(0).rawBitsAt(0, 1)), 0f)
        assertEquals(listOf(1.25f, 2.5f, 3.75f, 5f), seen)
    }

    @Test
    fun rejectsInvalidPropertyDimensionsAndFloat32Overflow() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixBank.fromNativeDoublePropertyFloat32(
                doubleArrayOf(1.0, 2.0),
                rowCount = 2,
                columnCount = 2,
                matrixCount = 1
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixBank.fromNativeDoublePropertyFloat32(
                doubleArrayOf(Double.NaN),
                rowCount = 1,
                columnCount = 1,
                matrixCount = 1
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixBank.fromNativeDoublePropertyFloat32(
                doubleArrayOf(Double.MAX_VALUE),
                rowCount = 1,
                columnCount = 1,
                matrixCount = 1
            )
        }
    }

    @Test
    fun validatesMatrixIndicesAndStorageWidth() {
        val bank = S5ApiBlockMatrixBank.fromNativeDoublePropertyFloat32(
            doubleArrayOf(1.0),
            rowCount = 1,
            columnCount = 1,
            matrixCount = 1
        )
        assertThrows(IllegalArgumentException::class.java) {
            bank.float32Matrix(1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            bank.float16Matrix(0)
        }
    }
}
