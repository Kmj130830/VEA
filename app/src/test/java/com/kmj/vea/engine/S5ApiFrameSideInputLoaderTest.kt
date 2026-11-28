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
}
