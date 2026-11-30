package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameParameterHistoryLoaderTest {
    private fun modelTree(
        frameWidth: Int = 2,
        frameCount: Int = 2,
        payload: String = "[1.0,2.0,5.0,6.0]"
    ): S5ApiFrameModelTreeIndex {
        val keys = S5ApiFrameModelPropertyKeys
        val historyObject = if (frameWidth == 0) {
            ""
        } else {
            ",\"${keys.AUXILIARY_HISTORY_MATRIX}\":{" +
                "\"${S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY}\":" +
                payload + "}"
        }
        val json = """{
            "\${keys.INITIAL_OPERATOR_BANK}":{},
            "\${keys.PRE_STAGE_ENABLED}":false,
            "\${keys.PRE_STAGE_BASE_INPUT_WIDTH}":$frameWidth,
            "\${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":$frameCount,
            "\${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
            "\${keys.STAGE_OBJECT_ARRAY}":[]
            $historyObject
        }"""
        return S5ApiFrameModelTreeIndex.from(S5ModelObjectTree.parseUtf8(json))
    }

    private class FixedDecoder(private val values: FloatArray) : S5TypedTensorDecoder {
        override fun decodeFloatArray(encoded: String): FloatArray {
            require(encoded.startsWith("*F32") || encoded.startsWith("*F16"))
            return values.copyOf()
        }

        override fun decodeInt32Array(encoded: String): IntArray =
            throw UnsupportedOperationException("Frame history values are floating point.")
    }

    @Test
    fun loadsNumericRowsIntoPaddedNativeHistoryStorage() {
        val history = S5ApiFrameParameterHistoryLoader.loadOrNull(modelTree())!!

        assertEquals(2, history.frameCount)
        assertEquals(2, history.frameWidth)
        assertEquals(8, history.rowStrideElements)
        assertArrayEquals(floatArrayOf(1f, 2f), history.copyFrame(0), 0f)
        assertArrayEquals(floatArrayOf(5f, 6f), history.copyFrame(1), 0f)
        val padded = history.copyPaddedStorage()
        assertArrayEquals(floatArrayOf(1f, 2f, 0f, 0f, 0f, 0f, 0f, 0f), padded.copyOfRange(0, 8), 0f)
        assertArrayEquals(floatArrayOf(5f, 6f, 0f, 0f, 0f, 0f, 0f, 0f), padded.copyOfRange(8, 16), 0f)
    }

    @Test
    fun loadsTypedF32AndF16RowsThroughTheNativeTensorDecoder() {
        for (marker in listOf("*F32packed", "*F16packed")) {
            val history = S5ApiFrameParameterHistoryLoader.loadOrNull(
                modelTree(payload = "\"$marker\""),
                tensorDecoder = FixedDecoder(floatArrayOf(1f, 2f, 5f, 6f))
            )!!
            assertArrayEquals(floatArrayOf(1f, 2f, 5f, 6f), history.copyCompactRows(), 0f)
        }
    }

    @Test
    fun selectsDirectRowsAndInterpolatesWithClampedNativeWeight() {
        val history = S5ApiFrameParameterHistoryLoader.loadOrNull(modelTree())!!

        assertArrayEquals(floatArrayOf(5f, 6f), history.selectFromNativeControls(1, -1f, Float.NaN), 0f)
        assertArrayEquals(floatArrayOf(3f, 4f), history.selectFromNativeControls(0, 1f, 0.5f), 0f)
        assertArrayEquals(floatArrayOf(5f, 6f), history.selectFromNativeControls(0, 1f, 5f), 0f)
    }

    @Test
    fun returnsNullForZeroNativeWidthAndRejectsMissingOrInconsistentPayload() {
        assertNull(S5ApiFrameParameterHistoryLoader.loadOrNull(modelTree(frameWidth = 0)))
        val missingNode = S5ApiFrameModelTreeIndex.from(
            S5ModelObjectTree.parseUtf8("""{
                "\${S5ApiFrameModelPropertyKeys.INITIAL_OPERATOR_BANK}":{},
                "\${S5ApiFrameModelPropertyKeys.PRE_STAGE_ENABLED}":false,
                "\${S5ApiFrameModelPropertyKeys.PRE_STAGE_BASE_INPUT_WIDTH}":2,
                "\${S5ApiFrameModelPropertyKeys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":2,
                "\${S5ApiFrameModelPropertyKeys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
                "\${S5ApiFrameModelPropertyKeys.STAGE_OBJECT_ARRAY}":[]
            }""")
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameParameterHistoryLoader.loadOrNull(missingNode)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameParameterHistoryLoader.loadOrNull(modelTree(payload = "[1.0,2.0]"))
        }
    }
}
