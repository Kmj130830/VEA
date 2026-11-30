package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameStageInnerOperatorBankLoaderTest {
    private fun stageWithPayload(payload: S5ModelValue): S5ApiFrameModelTreeIndex.StageNode {
        val keys = S5ApiFrameModelPropertyKeys
        val json = """
            {
                "${keys.INITIAL_OPERATOR_BANK}":{},
            "${keys.PRE_STAGE_ENABLED}":false,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
                "${keys.PRE_STAGE_ENABLED}":false,
                "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
                "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
                "${keys.STAGE_OBJECT_ARRAY}":[
                    {
                        "${keys.STAGE_INNER_OPERATOR_BANK}":{
                            "${S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY}":${payload.toJsonForTest()}
                        }
                    }
                ]
            }
        """.trimIndent()
        return S5ApiFrameModelTreeIndex.from(S5ModelObjectTree.parseUtf8(json)).stages.single()
    }

    @Test
    fun loadsNumericMatrixBankAndMapsMatricesIntoOrderedScratchOperators() {
        // Factory source order is [row][column][matrix]. Bank pointer
        // construction reverses source matrix order.
        val stage = stageWithPayload(
            S5ModelValue.ArrayValue(
                listOf(1.0, 3.0, 2.0, 4.0).map { S5ModelValue.NumberValue(it) }
            )
        )
        val operators = S5ApiFrameStageInnerOperatorBankLoader.load(
            stage = stage,
            channels = 1,
            innerOperatorCount = 2,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        assertEquals(2, operators.size)

        val scratch = FloatArray(2)
        operators[0].applyToScratch(floatArrayOf(5f), scratch)
        operators[1].applyToScratch(floatArrayOf(5f), scratch)

        // Native bank reversal: source bank 1 (3,4) is destination operator 0.
        assertArrayEquals(floatArrayOf(20f, 30f), scratch, 0f)
    }

    @Test
    fun loadsTypedHalfMatrixBankWithPortableFloat16Kernels() {
        val stage = stageWithPayload(S5ModelValue.StringValue("*F16packed"))
        val decoder = object : S5TypedTensorDecoder {
            override fun decodeFloatArray(encoded: String): FloatArray {
                require(encoded.startsWith("*F16"))
                return floatArrayOf(2f, 3f)
            }
            override fun decodeInt32Array(encoded: String): IntArray =
                throw UnsupportedOperationException("Inner operators use floating-point weights.")
        }
        val operators = S5ApiFrameStageInnerOperatorBankLoader.load(
            stage = stage,
            channels = 1,
            innerOperatorCount = 1,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT16,
            tensorDecoder = decoder
        )
        val scratch = FloatArray(2)
        operators.single().applyToScratch(floatArrayOf(4f), scratch)
        assertArrayEquals(floatArrayOf(8f, 12f), scratch, 0f)
    }

    @Test
    fun rejectsNonPositiveChannelsAndOperatorCount() {
        val stage = stageWithPayload(
            S5ModelValue.ArrayValue(listOf(S5ModelValue.NumberValue(1.0), S5ModelValue.NumberValue(2.0)))
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageInnerOperatorBankLoader.load(
                stage, 0, 1, S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageInnerOperatorBankLoader.load(
                stage, 1, 0, S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
    }

    private fun S5ModelValue.toJsonForTest(): String = when (this) {
        is S5ModelValue.ArrayValue -> values.joinToString(prefix = "[", postfix = "]") { it.toJsonForTest() }
        is S5ModelValue.NumberValue -> value.toString()
        is S5ModelValue.StringValue ->
            "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        is S5ModelValue.BooleanValue -> value.toString()
        is S5ModelValue.NullValue -> "null"
        is S5ModelValue.ObjectValue ->
            fields.entries.joinToString(prefix = "{", postfix = "}") {
                "\"" + it.key + "\":" + it.value.toJsonForTest()
            }
    }
}
