package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFramePreStageProjectionLoaderTest {
    private fun modelTree(
        optionalPreStage: String? = null
    ): S5ApiFrameModelTreeIndex {
        val keys = S5ApiFrameModelPropertyKeys
        val optional = optionalPreStage?.let {
            ",\"${keys.OPTIONAL_PRE_STAGE_OPERATOR}\":$it"
        } ?: ""
        val json = """{
            "${keys.INITIAL_OPERATOR_BANK}":{},
            "${keys.PRE_STAGE_ENABLED}":${optionalPreStage != null},
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
            "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
            "${keys.STAGE_OBJECT_ARRAY}":[]
            $optional
        }"""
        return S5ApiFrameModelTreeIndex.from(S5ModelObjectTree.parseUtf8(json))
    }

    @Test
    fun loadsOneMatrixAndProjectsPrefixPlusInterpolatedHistory() {
        val keys = S5ApiFrameModelPropertyKeys
        val tree = modelTree(
            """{"${S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY}":[1,2,3,4,5,6]}"""
        )
        val projection = S5ApiFramePreStageProjectionLoader.loadOrNull(
            modelTree = tree,
            inputFeatures = 3,
            outputFeatures = 2,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )!!

        val output = projection.projectNativeFrameInput(
            prefixFeatures = floatArrayOf(10f),
            historyFrameMajor = floatArrayOf(1f, 2f, 5f, 6f),
            historyFrameWidth = 2,
            frameIndex = 0,
            param8 = 1f,
            param9 = 0.5f
        )

        // Native input vector: [10, (1+5)/2, (2+6)/2] = [10,3,4].
        // Matrix rows: [1,2,3] and [4,5,6].
        assertEquals(3, projection.inputFeatures)
        assertEquals(2, projection.outputFeatures)
        assertArrayEquals(floatArrayOf(28f, 79f), output, 0f)
    }

    @Test
    fun supportsTypedHalfWeightsAndUsesTheNativeOverwriteSlot() {
        val keys = S5ApiFrameModelPropertyKeys
        val tree = modelTree(
            """{"${S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY}":"*F16packed"}"""
        )
        val decoder = object : S5TypedTensorDecoder {
            override fun decodeFloatArray(encoded: String): FloatArray {
                require(encoded.startsWith("*F16"))
                return floatArrayOf(2f, 3f)
            }
            override fun decodeInt32Array(encoded: String): IntArray =
                throw UnsupportedOperationException("Pre-stage weights are floating point.")
        }
        val projection = S5ApiFramePreStageProjectionLoader.loadOrNull(
            modelTree = tree,
            inputFeatures = 1,
            outputFeatures = 2,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT16,
            tensorDecoder = decoder
        )!!
        val result = projection.projectNativeFrameInput(
            prefixFeatures = floatArrayOf(0f),
            historyFrameMajor = floatArrayOf(4f),
            historyFrameWidth = 1,
            frameIndex = 0,
            param8 = -1f,
            param9 = 0f
        )
        assertArrayEquals(floatArrayOf(8f, 12f), result, 0f)
    }

    @Test
    fun returnsNullWhenTheOptionalRootNodeIsAbsent() {
        assertNull(
            S5ApiFramePreStageProjectionLoader.loadOrNull(
                modelTree = modelTree(),
                inputFeatures = 3,
                outputFeatures = 2,
                storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        )
    }

    @Test
    fun rejectsInputWidthMismatchAndNonPositiveGeometry() {
        val tree = modelTree(
            """{"${S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY}":[1,2,3,4,5,6]}"""
        )
        val projection = S5ApiFramePreStageProjectionLoader.loadOrNull(
            tree, true, 3, 2, S5ApiBlockMatrixStoragePrecision.FLOAT32
        )!!
        assertThrows(IllegalArgumentException::class.java) {
            projection.projectNativeFrameInput(
                prefixFeatures = floatArrayOf(1f),
                historyFrameMajor = floatArrayOf(2f),
                historyFrameWidth = 1,
                frameIndex = 0,
                param8 = -1f,
                param9 = 0f
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFramePreStageProjectionLoader.loadOrNull(
                tree, true, 0, 2, S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
    }

    @Test
    fun derivesPrefixOnlyPreStageMatrixWhenNativeHistoryWidthIsZero() {
        val tree = modelTree(
            """{"${S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY}":[2,3]}"""
        )
        val projection = S5ApiFramePreStageProjectionLoader.loadForFrame(
            modelTree = tree,
            prefixFeatureCount = 1,
            parameterHistory = null,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )!!

        assertEquals(1, projection.inputFeatures)
        assertEquals(2, projection.outputFeatures)
        assertArrayEquals(
            floatArrayOf(8f, 12f),
            projection.projectNativeFrameInput(
                prefixFeatures = floatArrayOf(4f),
                parameterHistory = null,
                frameIndex = 0,
                param8 = Float.NaN,
                param9 = Float.NaN
            ),
            0f
        )
    }

}
