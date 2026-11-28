package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiBlockMatrixType3LoaderTest {
    private fun packedFloat32(vararg values: Float): ByteArray {
        val buffer = ByteBuffer.allocate(4 + values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(byteArrayOf(0x2a, 0x46, 0x33, 0x32)) // *F32
        values.forEach(buffer::putFloat)
        return buffer.array()
    }

    private fun packedFloat16(vararg values: Short): ByteArray {
        val buffer = ByteBuffer.allocate(4 + values.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(byteArrayOf(0x2a, 0x46, 0x31, 0x36)) // *F16
        values.forEach(buffer::putShort)
        return buffer.array()
    }

    @Test
    fun f32PropertyCreatesFloat32BankAndReversesMatrixPointers() {
        val bank = S5ApiBlockMatrixBank.fromNativeType3PackedProperty(
            encodedProperty = packedFloat32(10f, 20f, 30f, 40f),
            rowCount = 1,
            columnCount = 2,
            matrixCount = 2,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )

        assertEquals(20f, bank.float32Matrix(0).valueAt(0, 0), 0f)
        assertEquals(10f, bank.float32Matrix(1).valueAt(0, 0), 0f)
        assertEquals(40f, bank.float32Matrix(0).valueAt(0, 1), 0f)
        assertEquals(30f, bank.float32Matrix(1).valueAt(0, 1), 0f)
    }

    @Test
    fun f32PropertyCanFeedBlockMatrix16ThroughInjectedContextEncoder() {
        val seen = mutableListOf<Float>()
        val bank = S5ApiBlockMatrixBank.fromNativeType3PackedProperty(
            encodedProperty = packedFloat32(1.25f, 2.5f),
            rowCount = 1,
            columnCount = 1,
            matrixCount = 2,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT16,
            float16Encoder = S5ApiBlockMatrixFloat16Encoder { value ->
                seen += value
                (value * 32f).toInt().toShort()
            }
        )

        assertEquals(40.toShort(), bank.float16Matrix(1).rawBitsAt(0, 0))
        assertEquals(80.toShort(), bank.float16Matrix(0).rawBitsAt(0, 0))
        assertEquals(listOf(1.25f, 2.5f), seen)
    }

    @Test
    fun f16PropertyPreservesRawBitsInReverseBlockMatrix16Order() {
        val bank = S5ApiBlockMatrixBank.fromNativeType3PackedProperty(
            encodedProperty = packedFloat16(0x3c00.toShort(), 0x4000.toShort()),
            rowCount = 1,
            columnCount = 1,
            matrixCount = 2,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT16
        )

        assertEquals(0x4000.toShort(), bank.float16Matrix(0).rawBitsAt(0, 0))
        assertEquals(0x3c00.toShort(), bank.float16Matrix(1).rawBitsAt(0, 0))
        assertEquals(1f, S5ApiIeee754Half.toFloat(bank.float16Matrix(1).rawBitsAt(0, 0)), 0f)
    }

    @Test
    fun rejectsWrongTagPayloadSizeAndUnsupportedPrecisionPair() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixBank.fromNativeType3PackedProperty(
                encodedProperty = byteArrayOf(1, 2, 3, 4, 5),
                rowCount = 1,
                columnCount = 1,
                matrixCount = 1,
                storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixBank.fromNativeType3PackedProperty(
                encodedProperty = packedFloat32(1f, 2f),
                rowCount = 1,
                columnCount = 1,
                matrixCount = 1,
                storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixBank.fromNativeType3PackedProperty(
                encodedProperty = packedFloat16(0x3c00.toShort()),
                rowCount = 1,
                columnCount = 1,
                matrixCount = 1,
                storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
    }
}
