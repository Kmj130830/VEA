package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiFrameStageConditioningLoaderTest {
    private fun stageWithSideInput(payload: S5ModelValue): S5ApiFrameModelTreeIndex.StageNode {
        val keys = S5ApiFrameModelPropertyKeys
        val root = S5ModelObjectTree.parseUtf8(
            """{
                "${keys.INITIAL_OPERATOR_BANK}":{},
            "${keys.PRE_STAGE_ENABLED}":false,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
                "${keys.PRE_STAGE_ENABLED}":false,
                "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
                "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":32,
                "${keys.STAGE_OBJECT_ARRAY}":[
                    {
                        "${keys.STAGE_SIDE_INPUTS}":{
                            "${S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY}":${payload.toJsonForTest()}
                        }
                    }
                ]
            }"""
        )
        return S5ApiFrameModelTreeIndex.from(root).stages.single()
    }

    private fun stageWithoutSideInput(): S5ApiFrameModelTreeIndex.StageNode {
        val keys = S5ApiFrameModelPropertyKeys
        val root = S5ModelObjectTree.parseUtf8(
            """{"${keys.INITIAL_OPERATOR_BANK}":{},"${keys.FINAL_OUTPUT_VECTOR_WIDTH}":32,"${keys.STAGE_OBJECT_ARRAY}":[{}]}"""
        )
        return S5ApiFrameModelTreeIndex.from(root).stages.single()
    }

    private class FixedDecoder(
        private val values: FloatArray
    ) : S5TypedTensorDecoder {
        override fun decodeFloatArray(encoded: String): FloatArray {
            require(encoded.startsWith("*F32") || encoded.startsWith("*F16"))
            return values.copyOf()
        }

        override fun decodeInt32Array(encoded: String): IntArray =
            throw UnsupportedOperationException("Side inputs must be floating-point tensors.")
    }

    @Test
    fun joinsNumericModelTreePayloadToPerStageDescriptorsAndMatrix() {
        val payload = S5ModelValue.ArrayValue(
            listOf(1.0, 2.0, 3.0, 4.0, 10.0, 20.0, 30.0, 40.0)
                .map { S5ModelValue.NumberValue(it) }
        )
        val conditioning = S5ApiFrameStageConditioningLoader.loadOrNull(
            stage = stageWithSideInput(payload),
            featureWidth = 2,
            timelineRowCount = 4,
            ranges = listOf(S5ApiFrameSideInputRange(1, 2)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )!!

        assertEquals(1, conditioning.sideInputs.size)
        val matrix = conditioning.intermediateMatrix32!!
        assertEquals(2, matrix.layout.rowCount)
        assertEquals(2, matrix.layout.columnCount)
        assertArrayEquals(floatArrayOf(1f, 4f), FloatArray(2) { matrix.valueAt(0, it) }, 0f)
        assertArrayEquals(floatArrayOf(10f, 40f), FloatArray(2) { matrix.valueAt(1, it) }, 0f)

        val selected = FloatArray(2)
        conditioning.sideInputs.single().addTo(selected, 0)
        assertArrayEquals(floatArrayOf(2f, 20f), selected, 0f)
    }

    @Test
    fun joinsTypedFloat32ModelTreePayloadToTheConditioningMatrix() {
        val conditioning = S5ApiFrameStageConditioningLoader.loadOrNull(
            stage = stageWithSideInput(S5ModelValue.StringValue("*F32packed")),
            featureWidth = 2,
            timelineRowCount = 3,
            ranges = listOf(S5ApiFrameSideInputRange(1, 1)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
            tensorDecoder = FixedDecoder(floatArrayOf(1f, 2f, 3f, 10f, 20f, 30f))
        )!!

        val matrix = conditioning.intermediateMatrix32!!
        assertArrayEquals(floatArrayOf(1f, 3f), FloatArray(2) { matrix.valueAt(0, it) }, 0f)
        assertArrayEquals(floatArrayOf(10f, 30f), FloatArray(2) { matrix.valueAt(1, it) }, 0f)
    }

    @Test
    fun returnsNullOnlyForAnAbsentSideInputWithNoRanges() {
        assertNull(
            S5ApiFrameStageConditioningLoader.loadOrNull(
                stage = stageWithoutSideInput(),
                featureWidth = 2,
                timelineRowCount = 3,
                ranges = emptyList(),
                storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageConditioningLoader.loadOrNull(
                stage = stageWithoutSideInput(),
                featureWidth = 2,
                timelineRowCount = 3,
                ranges = listOf(S5ApiFrameSideInputRange(0, 1)),
                storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
    }

    @Test
    fun rejectsPayloadsWithAnUnknownTypeOrInconsistentGeometry() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageConditioningLoader.loadOrNull(
                stage = stageWithSideInput(S5ModelValue.BooleanValue(true)),
                featureWidth = 2,
                timelineRowCount = 1,
                ranges = emptyList(),
                storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageConditioningLoader.loadOrNull(
                stage = stageWithSideInput(
                    S5ModelValue.ArrayValue(listOf(S5ModelValue.NumberValue(1.0)))
                ),
                featureWidth = 2,
                timelineRowCount = 1,
                ranges = emptyList(),
                storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
    }

    private fun S5ModelValue.toJsonForTest(): String = when (this) {
        is S5ModelValue.ArrayValue -> values.joinToString(prefix = "[", postfix = "]") {
            it.toJsonForTest()
        }
        is S5ModelValue.NumberValue -> value.toString()
        is S5ModelValue.StringValue -> "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        is S5ModelValue.BooleanValue -> value.toString()
        is S5ModelValue.NullValue -> "null"
        is S5ModelValue.ObjectValue -> fields.entries.joinToString(prefix = "{", postfix = "}") {
            "\"" + it.key + "\":" + it.value.toJsonForTest()
        }
    }
}
