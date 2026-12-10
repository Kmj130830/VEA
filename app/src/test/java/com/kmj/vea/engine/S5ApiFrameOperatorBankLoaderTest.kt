package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameOperatorBankLoaderTest {
    @Test
    fun payloadPropertyKeyMatchesTheNativeWeightParameterHash() {
        assertEquals(
            "30c16498ff30815c43d58f610a91f938",
            S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY
        )
        assertEquals(
            S5ModelTensorKey.deriveParameterName("weight"),
            S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY
        )
    }

    private class FixedDecoder(
        private val values: FloatArray
    ) : S5TypedTensorDecoder {
        override fun decodeFloatArray(encoded: String): FloatArray {
            require(encoded.startsWith("*F32") || encoded.startsWith("*F16"))
            return values.copyOf()
        }

        override fun decodeInt32Array(encoded: String): IntArray =
            throw UnsupportedOperationException("Integer tensors are not operator weights.")
    }

    private fun node(payload: S5ModelValue): S5ModelValue.ObjectValue =
        S5ModelValue.ObjectValue(
            mapOf(S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY to payload)
        )

    @Test
    fun readsNumericDoublePayloadAndPreservesNativeReverseBankOrder() {
        val bank = S5ApiFrameOperatorBankLoader.load(
            operatorNode = node(
                S5ModelValue.ArrayValue(
                    listOf(1.0, 2.0, 3.0, 4.0).map { S5ModelValue.NumberValue(it) }
                )
            ),
            rowCount = 1,
            columnCount = 2,
            matrixCount = 2,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )

        assertEquals(2.0f, bank.float32Matrix(0).valueAt(0, 0), 0.0f)
        assertEquals(4.0f, bank.float32Matrix(0).valueAt(0, 1), 0.0f)
        assertEquals(1.0f, bank.float32Matrix(1).valueAt(0, 0), 0.0f)
        assertEquals(3.0f, bank.float32Matrix(1).valueAt(0, 1), 0.0f)
    }

    @Test
    fun readsPackedFloat32PayloadThroughInjectedDecoder() {
        val bank = S5ApiFrameOperatorBankLoader.load(
            operatorNode = node(S5ModelValue.StringValue("*F32packed")),
            rowCount = 1,
            columnCount = 2,
            matrixCount = 1,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
            tensorDecoder = FixedDecoder(floatArrayOf(1.25f, -2.5f))
        )

        assertEquals(1.25f, bank.float32Matrix(0).valueAt(0, 0), 0.0f)
        assertEquals(-2.5f, bank.float32Matrix(0).valueAt(0, 1), 0.0f)
    }

    @Test
    fun convertsPackedFloat32ToFloat16OnlyThroughInjectedContextEncoder() {
        val bank = S5ApiFrameOperatorBankLoader.load(
            operatorNode = node(S5ModelValue.StringValue("*F32packed")),
            rowCount = 1,
            columnCount = 2,
            matrixCount = 1,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT16,
            float16Encoder = S5ApiBlockMatrixFloat16Encoder { it.toInt().toShort() },
            tensorDecoder = FixedDecoder(floatArrayOf(3.0f, -4.0f))
        )

        assertEquals(3, bank.float16Matrix(0).rawBitsAt(0, 0).toInt())
        assertEquals(-4, bank.float16Matrix(0).rawBitsAt(0, 1).toInt())
    }

    @Test
    fun preservesFinitePackedFloat16ValuesAsRawHalfBits() {
        val bank = S5ApiFrameOperatorBankLoader.load(
            operatorNode = node(S5ModelValue.StringValue("*F16packed")),
            rowCount = 1,
            columnCount = 2,
            matrixCount = 1,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT16,
            tensorDecoder = FixedDecoder(floatArrayOf(1.0f, -2.5f))
        )

        assertEquals(0x3c00, bank.float16Matrix(0).rawBitsAt(0, 0).toInt() and 0xffff)
        assertEquals(0xc100, bank.float16Matrix(0).rawBitsAt(0, 1).toInt() and 0xffff)
    }

    @Test
    fun rejectsMissingPayloadWrongTypesAndMismatchedDimensions() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameOperatorBankLoader.load(
                S5ModelValue.ObjectValue(emptyMap()),
                1, 1, 1, S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameOperatorBankLoader.load(
                node(S5ModelValue.BooleanValue(true)),
                1, 1, 1, S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameOperatorBankLoader.load(
                node(S5ModelValue.StringValue("*F32packed")),
                1, 3, 1, S5ApiBlockMatrixStoragePrecision.FLOAT32,
                tensorDecoder = FixedDecoder(floatArrayOf(1.0f, 2.0f))
            )
        }
    }
}
