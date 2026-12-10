package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Adapter from a generic S5API operator object to its BlockMatrix bank.
 *
 * Static trace: FUN_18001e360 looks up the single fixed payload member below.
 * Its dimensions and number of matrices are supplied by the native caller,
 * so this adapter requires those dimensions explicitly instead of inferring
 * them from tensor length or neighbouring model fields.
 *
 * The model-object key map does not establish that every such operator belongs
 * to the Megpoid VTMG acoustic head. The caller must only pass a node whose
 * role and dimensions were independently established.
 */
object S5ApiFrameOperatorBankLoader {
    const val PAYLOAD_PROPERTY_KEY = "30c16498ff30815c43d58f610a91f938"

    fun load(
        operatorNode: S5ModelValue.ObjectValue,
        rowCount: Int,
        columnCount: Int,
        matrixCount: Int,
        storagePrecision: S5ApiBlockMatrixStoragePrecision,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5ApiBlockMatrixBank {
        require(rowCount > 0 && columnCount > 0 && matrixCount > 0) {
            "Operator bank dimensions must be positive."
        }
        val valueCount = rowCount.toLong() * columnCount.toLong() * matrixCount.toLong()
        require(valueCount <= Int.MAX_VALUE.toLong()) {
            "Operator bank payload exceeds the supported array limit."
        }

        val payload = operatorNode.fields[PAYLOAD_PROPERTY_KEY]
            ?: throw IllegalArgumentException(
                "Operator object is missing payload property '" + PAYLOAD_PROPERTY_KEY + "'."
            )

        return when (payload) {
            is S5ModelValue.ArrayValue -> {
                val values = DoubleArray(payload.values.size) { index ->
                    val number = payload.values[index] as? S5ModelValue.NumberValue
                        ?: throw IllegalArgumentException(
                            "Numeric operator payload contains a non-number at index " + index + "."
                        )
                    number.value
                }
                when (storagePrecision) {
                    S5ApiBlockMatrixStoragePrecision.FLOAT32 ->
                        S5ApiBlockMatrixBank.fromNativeDoublePropertyFloat32(
                            values, rowCount, columnCount, matrixCount
                        )
                    S5ApiBlockMatrixStoragePrecision.FLOAT16 ->
                        S5ApiBlockMatrixBank.fromNativeDoublePropertyFloat16(
                            values,
                            rowCount,
                            columnCount,
                            matrixCount,
                            requireNotNull(float16Encoder) {
                                "Float16 operator storage requires the render-context encoder."
                            }
                        )
                }
            }

            is S5ModelValue.StringValue -> {
                val encoded = payload.value
                require(encoded.startsWith("*F32") || encoded.startsWith("*F16")) {
                    "Packed operator payload must use the *F32 or *F16 marker."
                }
                val decoded = tensorDecoder.decodeFloatArray(encoded)
                require(decoded.size.toLong() == valueCount) {
                    "Decoded operator payload length does not match the supplied matrix geometry."
                }
                require(decoded.all { it.isFinite() }) {
                    "Packed operator payload contains a non-finite value."
                }
                val rawProperty = when {
                    encoded.startsWith("*F32") -> packFloat32Property(decoded)
                    else -> packFloat16Property(decoded)
                }
                S5ApiBlockMatrixBank.fromNativeType3PackedProperty(
                    encodedProperty = rawProperty,
                    rowCount = rowCount,
                    columnCount = columnCount,
                    matrixCount = matrixCount,
                    storagePrecision = storagePrecision,
                    float16Encoder = float16Encoder
                )
            }

            else -> throw IllegalArgumentException(
                "Operator payload must be a numeric array or a packed *F32/*F16 string."
            )
        }
    }

    private fun packFloat32Property(values: FloatArray): ByteArray {
        val output = ByteBuffer.allocate(4 + values.size * Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        output.put(byteArrayOf(0x2a, 0x46, 0x33, 0x32))
        values.forEach { output.putFloat(it) }
        return output.array()
    }

    /**
     * The native decoder expands *F16 values exactly into float32. Converting
     * those finite values back to IEEE binary16 recovers the original finite
     * half values; NaN/Inf values are rejected above rather than canonicalized.
     */
    private fun packFloat16Property(values: FloatArray): ByteArray {
        val output = ByteBuffer.allocate(4 + values.size * Short.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        output.put(byteArrayOf(0x2a, 0x46, 0x31, 0x36))
        values.forEach { output.putShort(floatToBinary16Bits(it)) }
        return output.array()
    }

    private fun floatToBinary16Bits(value: Float): Short {
        require(value.isFinite())
        val bits = value.toRawBits()
        val sign = (bits ushr 16) and 0x8000
        var exponent = ((bits ushr 23) and 0xff) - 127 + 15
        var mantissa = bits and 0x7fffff

        if (exponent <= 0) {
            if (exponent < -10) return sign.toShort()
            mantissa = mantissa or 0x800000
            val shift = 14 - exponent
            var halfMantissa = mantissa ushr shift
            val remainderMask = (1 shl shift) - 1
            val remainder = mantissa and remainderMask
            val halfway = 1 shl (shift - 1)
            if (remainder > halfway || (remainder == halfway && (halfMantissa and 1) != 0)) {
                halfMantissa++
            }
            return (sign or halfMantissa).toShort()
        }

        if (exponent >= 31) {
            throw IllegalArgumentException("Float value exceeds finite binary16 range.")
        }

        var halfMantissa = mantissa ushr 13
        val remainder = mantissa and 0x1fff
        if (remainder > 0x1000 || (remainder == 0x1000 && (halfMantissa and 1) != 0)) {
            halfMantissa++
            if (halfMantissa == 0x400) {
                halfMantissa = 0
                exponent++
                if (exponent >= 31) {
                    throw IllegalArgumentException("Float value exceeds finite binary16 range.")
                }
            }
        }
        return (sign or (exponent shl 10) or halfMantissa).toShort()
    }
}
