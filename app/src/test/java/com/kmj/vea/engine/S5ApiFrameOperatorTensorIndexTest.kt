package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiFrameOperatorTensorIndexTest {
    private class FixedDecoder(private val values: FloatArray) : S5TypedTensorDecoder {
        override fun decodeFloatArray(encoded: String): FloatArray {
            require(encoded.startsWith("*F32") || encoded.startsWith("*F16"))
            return values.copyOf()
        }

        override fun decodeInt32Array(encoded: String): IntArray =
            throw UnsupportedOperationException("Frame operator tensors are floating point.")
    }

    @Test
    fun resolvesActualMegpoidWeightAndBiasKeysFromNativeParameterNames() {
        assertEquals(
            "30c16498ff30815c43d58f610a91f938",
            S5ModelTensorKey.deriveParameterName("weight")
        )
        assertEquals(
            "c169d8ef47cc23f097ff312d08a6f829",
            S5ModelTensorKey.deriveParameterName("bias")
        )

        val node = S5ModelValue.ObjectValue(
            mapOf(
                S5ApiFrameOperatorTensorIndex.WEIGHT_PROPERTY_KEY to
                    S5ModelValue.StringValue("*F32weight"),
                S5ApiFrameOperatorTensorIndex.BIAS_PROPERTY_KEY to
                    S5ModelValue.StringValue("*F32bias")
            )
        )
        val index = S5ApiFrameOperatorTensorIndex.from(node)

        assertEquals("*F32", index.weight.marker)
        assertEquals("weight", index.weight.propertyName)
        assertEquals("*F32", index.bias!!.marker)
        assertEquals("bias", index.bias.propertyName)
    }

    @Test
    fun decodesWeightAndOptionalBiasWithoutAssumingMatrixGeometry() {
        val node = S5ModelValue.ObjectValue(
            mapOf(
                S5ApiFrameOperatorTensorIndex.WEIGHT_PROPERTY_KEY to
                    S5ModelValue.StringValue("*F32packed-weight"),
                S5ApiFrameOperatorTensorIndex.BIAS_PROPERTY_KEY to
                    S5ModelValue.StringValue("*F16packed-bias")
            )
        )
        val index = S5ApiFrameOperatorTensorIndex.from(node)

        assertArrayEquals(
            floatArrayOf(1f, 2f, 3f),
            index.weight.decodeFloatArray(FixedDecoder(floatArrayOf(1f, 2f, 3f))),
            0f
        )
        assertArrayEquals(
            floatArrayOf(0.25f, -0.5f),
            index.bias!!.decodeFloatArray(FixedDecoder(floatArrayOf(0.25f, -0.5f))),
            0f
        )
    }

    @Test
    fun supportsTerminalOperatorsThatHaveNoBiasMember() {
        val node = S5ModelValue.ObjectValue(
            mapOf(
                S5ApiFrameOperatorTensorIndex.WEIGHT_PROPERTY_KEY to
                    S5ModelValue.StringValue("*F32terminal")
            )
        )
        val index = S5ApiFrameOperatorTensorIndex.from(node)

        assertEquals(S5ApiFrameOperatorTensorIndex.WEIGHT_PROPERTY_KEY, index.weight.lookupKey)
        assertNull(index.bias)
    }

    @Test
    fun rejectsMissingOrMalformedWeightAndMalformedOptionalBias() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameOperatorTensorIndex.from(S5ModelValue.ObjectValue(emptyMap()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameOperatorTensorIndex.from(
                S5ModelValue.ObjectValue(
                    mapOf(S5ApiFrameOperatorTensorIndex.WEIGHT_PROPERTY_KEY to
                        S5ModelValue.NumberValue(1.0))
                )
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameOperatorTensorIndex.from(
                S5ModelValue.ObjectValue(
                    mapOf(S5ApiFrameOperatorTensorIndex.WEIGHT_PROPERTY_KEY to
                        S5ModelValue.StringValue("*S32unsupported"))
                )
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameOperatorTensorIndex.from(
                S5ModelValue.ObjectValue(
                    mapOf(
                        S5ApiFrameOperatorTensorIndex.WEIGHT_PROPERTY_KEY to
                            S5ModelValue.StringValue("*F32valid"),
                        S5ApiFrameOperatorTensorIndex.BIAS_PROPERTY_KEY to
                            S5ModelValue.ArrayValue(emptyList())
                    )
                )
            )
        }
    }

    @Test
    fun rejectsNonFiniteDecodedValues() {
        val index = S5ApiFrameOperatorTensorIndex.from(
            S5ModelValue.ObjectValue(
                mapOf(S5ApiFrameOperatorTensorIndex.WEIGHT_PROPERTY_KEY to
                    S5ModelValue.StringValue("*F32packed"))
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            index.weight.decodeFloatArray(FixedDecoder(floatArrayOf(Float.NaN)))
        }
    }
}
