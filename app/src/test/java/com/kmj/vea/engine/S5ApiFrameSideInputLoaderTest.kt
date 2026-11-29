package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameSideInputLoaderTest {
    private fun node(payload: S5ModelValue): S5ModelValue.ObjectValue =
        S5ModelValue.ObjectValue(
            mapOf(S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY to payload)
        )

    @Test
    fun loadsNumericFeatureMajorModelPayloadIntoNativeSideInputLayout() {
        val loaded = S5ApiFrameSideInputLoader.loadNumericProperty(
            sideInputNode = node(
                S5ModelValue.ArrayValue(
                    listOf(1.0, 2.0, 10.0, 20.0, 100.0, 200.0)
                        .map { S5ModelValue.NumberValue(it) }
                )
            ),
            featureWidth = 3,
            rowCount = 2
        )
        val row0 = FloatArray(3)
        val row1 = FloatArray(3)
        loaded.addTo(row0, 0)
        loaded.addTo(row1, 1)
        assertArrayEquals(floatArrayOf(1f, 10f, 100f), row0, 0f)
        assertArrayEquals(floatArrayOf(2f, 20f, 200f), row1, 0f)
    }

    @Test
    fun rejectsMissingWrongTypedAndNonNumericProperties() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameSideInputLoader.loadNumericProperty(
                S5ModelValue.ObjectValue(emptyMap()), 1, 1
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameSideInputLoader.loadNumericProperty(
                node(S5ModelValue.StringValue("*F16unknown-marker")), 1, 1
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameSideInputLoader.loadNumericProperty(
                node(
                    S5ModelValue.ArrayValue(
                        listOf(S5ModelValue.NumberValue(1.0), S5ModelValue.BooleanValue(true))
                    )
                ),
                2, 1
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameSideInputLoader.loadNumericProperty(
                node(S5ModelValue.ArrayValue(listOf(S5ModelValue.NumberValue(1.0)))),
                2, 1
            )
        }
    }

    private class FixedDecoder(
        private val decodedValues: FloatArray
    ) : S5TypedTensorDecoder {
        override fun decodeFloatArray(encoded: String): FloatArray {
            require(encoded.startsWith("*F32") || encoded.startsWith("*F16"))
            return decodedValues.copyOf()
        }

        override fun decodeInt32Array(encoded: String): IntArray =
            throw UnsupportedOperationException("Side inputs are floating-point tensors.")
    }

    @Test
    fun loadsTypedFloat32SideInputInNativeRowMajorOrder() {
        val loaded = S5ApiFrameSideInputLoader.loadTypedStringProperty(
            sideInputNode = node(S5ModelValue.StringValue("*F32packed")),
            featureWidth = 3,
            rowCount = 2,
            tensorDecoder = FixedDecoder(floatArrayOf(1f, 2f, 10f, 20f, 100f, 200f))
        )
        val row0 = FloatArray(3)
        val row1 = FloatArray(3)
        loaded.addTo(row0, 0)
        loaded.addTo(row1, 1)
        assertArrayEquals(floatArrayOf(1f, 10f, 100f), row0, 0f)
        assertArrayEquals(floatArrayOf(2f, 20f, 200f), row1, 0f)
    }

    @Test
    fun expandsTypedFloat16SideInputThroughTheNativeTensorDecoder() {
        val loaded = S5ApiFrameSideInputLoader.loadTypedStringProperty(
            sideInputNode = node(S5ModelValue.StringValue("*F16packed")),
            featureWidth = 2,
            rowCount = 2,
            tensorDecoder = FixedDecoder(floatArrayOf(1.5f, 3.25f, -2f, 4f))
        )
        val row0 = FloatArray(2)
        val row1 = FloatArray(2)
        loaded.addTo(row0, 0)
        loaded.addTo(row1, 1)
        assertArrayEquals(floatArrayOf(1.5f, -2f), row0, 0f)
        assertArrayEquals(floatArrayOf(3.25f, 4f), row1, 0f)
    }

    @Test
    fun rejectsUnknownTypedMarkersAndMismatchedDecodedSizes() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameSideInputLoader.loadTypedStringProperty(
                node(S5ModelValue.StringValue("*S32unknown")),
                1, 1, FixedDecoder(floatArrayOf(1f))
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameSideInputLoader.loadTypedStringProperty(
                node(S5ModelValue.StringValue("*F32packed")),
                2, 2, FixedDecoder(floatArrayOf(1f, 2f))
            )
        }
    }

}
