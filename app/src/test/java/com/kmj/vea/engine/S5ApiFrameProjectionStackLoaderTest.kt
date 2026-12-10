package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.tanh

class S5ApiFrameProjectionStackLoaderTest {
    private class SizedFloatDecoder : S5TypedTensorDecoder {
        override fun decodeFloatArray(encoded: String): FloatArray {
            require(encoded.startsWith("*F32:"))
            val count = encoded.substringAfter(':').toInt()
            return FloatArray(count) { if (count <= 256) 1f else 0f }
        }

        override fun decodeInt32Array(encoded: String): IntArray =
            throw UnsupportedOperationException("Projection fixtures use numeric geometry.")
    }

    private fun modelTree(): S5ModelObjectTree {
        val keys = S5ApiFrameProjectionModelTreeIndex
        val frame = S5ApiFrameModelPropertyKeys
        val weight = S5ApiFrameOperatorTensorIndex.WEIGHT_PROPERTY_KEY
        val bias = S5ApiFrameOperatorTensorIndex.BIAS_PROPERTY_KEY
        val hiddenOperator = """{"$weight":"*F32:16384","$bias":"*F32:128"}"""
        val finalOperator = """{"$weight":"*F32:5120","$bias":"*F32:40"}"""
        val json = """
            {
              "${frame.FRAME_CONFIGURATION}": {
                "${keys.BRANCH_COUNT_KEY}": 1,
                "${keys.HIDDEN_LAYER_COUNT_KEY}": 1,
                "${keys.HIDDEN_WIDTH_KEY}": [128],
                "${keys.BRANCH_OUTPUT_WIDTHS_KEY}": 40,
                "${frame.FINAL_OUTPUT_VECTOR_WIDTH}": 128
              },
              "${keys.HIDDEN_PROJECTION_TABLE_KEY}": [[
                {"${keys.HIDDEN_LAYER_OPERATOR_KEY}": $hiddenOperator}
              ]],
              "${keys.FINAL_PROJECTION_TABLE_KEY}": [$finalOperator]
            }
        """.trimIndent()
        return S5ModelObjectTree.parseUtf8(json)
    }

    @Test
    fun loadsNative128To128HiddenAnd128To40FinalProjectionWithBiases() {
        val modelIndex = S5ApiFrameProjectionModelTreeIndex.from(modelTree())
        val stack = S5ApiFrameProjectionStackLoader.load(
            modelIndex = modelIndex,
            branchIndex = 0,
            hiddenActivation = S5ApiFrameHiddenActivation.TANH,
            clampLeakyReluToFour = false,
            finalTanhEnabled = true,
            tensorDecoder = SizedFloatDecoder()
        )

        assertEquals(128, stack.inputFeatures)
        assertEquals(128, stack.hiddenFeatures)
        assertEquals(1, stack.preOutputLayerCount)
        assertEquals(40, stack.outputFeatures)

        val output = stack.forward(FloatArray(128))
        assertEquals(40, output.size)
        val expected = tanh(1.0).toFloat()
        assertTrue(output.all { kotlin.math.abs(it - expected) < 0.0001f })
    }

    @Test
    fun keepsNativeFinalTanhFlagAsAnExplicitRuntimeSetting() {
        val modelIndex = S5ApiFrameProjectionModelTreeIndex.from(modelTree())
        val stack = S5ApiFrameProjectionStackLoader.load(
            modelIndex = modelIndex,
            branchIndex = 0,
            hiddenActivation = S5ApiFrameHiddenActivation.LEAKY_RELU,
            clampLeakyReluToFour = true,
            finalTanhEnabled = false,
            tensorDecoder = SizedFloatDecoder()
        )

        val output = stack.forward(FloatArray(128))
        assertEquals(40, output.size)
        assertTrue(output.all { kotlin.math.abs(it - 1f) < 0.0001f })
    }
}
