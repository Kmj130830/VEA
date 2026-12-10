package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiFrameProjectionModelTreeIndexTest {
    private fun tree(
        branchCount: Int = 1,
        hiddenLayerCount: Int = 1,
        hiddenWidth: Int = 128,
        frameOutputWidth: Int = 128,
        branchOutputWidths: String = "40",
        hiddenBranches: Int = 1,
        hiddenLayersPerBranch: Int = 1,
        finalBranches: Int = 1
    ): S5ModelObjectTree {
        val keys = S5ApiFrameProjectionModelTreeIndex
        val frameKeys = S5ApiFrameModelPropertyKeys
        val config = """
            {
              "${keys.BRANCH_COUNT_KEY}": $branchCount,
              "${keys.HIDDEN_LAYER_COUNT_KEY}": $hiddenLayerCount,
              "${keys.HIDDEN_WIDTH_KEY}": [$hiddenWidth],
              "${keys.BRANCH_OUTPUT_WIDTHS_KEY}": $branchOutputWidths,
              "${frameKeys.FINAL_OUTPUT_VECTOR_WIDTH}": $frameOutputWidth
            }
        """.trimIndent()
        val hidden = List(hiddenBranches) {
            List(hiddenLayersPerBranch) { """{"${keys.HIDDEN_LAYER_OPERATOR_KEY}":{}}""" }
                .joinToString(",", prefix = "[", postfix = "]")
        }.joinToString(",", prefix = "[", postfix = "]")
        val final = List(finalBranches) { "{}" }.joinToString(",", prefix = "[", postfix = "]")
        val json = """
            {
              "${frameKeys.FRAME_CONFIGURATION}": $config,
              "${keys.HIDDEN_PROJECTION_TABLE_KEY}": $hidden,
              "${keys.FINAL_PROJECTION_TABLE_KEY}": $final
            }
        """.trimIndent()
        return S5ModelObjectTree.parseUtf8(json.toByteArray())
    }

    private fun operatorNode(weightCount: Int, biasCount: Int): String {
        val weight = S5ApiFrameOperatorTensorIndex.WEIGHT_PROPERTY_KEY
        val bias = S5ApiFrameOperatorTensorIndex.BIAS_PROPERTY_KEY
        return """{"$weight":"*F32:$weightCount","$bias":"*F32:$biasCount"}"""
    }

    @Test
    fun indexesOneBranchOneHiddenLayerAndFortyOutputFeatures() {
        val base = tree()
        val keys = S5ApiFrameProjectionModelTreeIndex
        val frame = base.root.fields.toMutableMap()
        val hidden = S5ModelValue.ArrayValue(
            listOf(
                S5ModelValue.ArrayValue(
                    listOf(
                        S5ModelValue.ObjectValue(
                            mapOf(
                                keys.HIDDEN_LAYER_OPERATOR_KEY to
                                    S5ModelObjectTree.parseUtf8(
                                        operatorNode(16_384, 128).toByteArray()
                                    ).root
                            )
                        )
                    )
                )
            )
        )
        val final = S5ModelValue.ArrayValue(
            listOf(
                S5ModelObjectTree.parseUtf8(operatorNode(5_120, 40).toByteArray()).root
            )
        )
        frame[keys.HIDDEN_PROJECTION_TABLE_KEY] = hidden
        frame[keys.FINAL_PROJECTION_TABLE_KEY] = final
        val modelTree = S5ModelObjectTree.fromRoot(
            S5ModelValue.ObjectValue(frame)
        )

        val index = S5ApiFrameProjectionModelTreeIndex.from(modelTree)

        assertEquals(1, index.branchCount)
        assertEquals(1, index.hiddenLayerCount)
        assertEquals(128, index.hiddenWidth)
        assertEquals(128, index.hiddenInputWidth)
        assertEquals(40, index.outputWidth)
        assertEquals(0, index.branch(0).outputOffset)
        assertEquals(40, index.branch(0).outputWidth)
        assertEquals(1, index.branch(0).hiddenLayers.size)
        assertEquals(16_384, index.branch(0).hiddenLayers.single().weight.decodeFloatArray(
            object : S5TypedTensorDecoder {
                override fun decodeFloatArray(encoded: String) =
                    FloatArray(encoded.substringAfter(':').toInt())
                override fun decodeInt32Array(encoded: String) = IntArray(0)
            }
        ).size)
        assertEquals(40, index.branch(0).finalOperator.bias!!.decodeFloatArray(
            object : S5TypedTensorDecoder {
                override fun decodeFloatArray(encoded: String) =
                    FloatArray(encoded.substringAfter(':').toInt())
                override fun decodeInt32Array(encoded: String) = IntArray(0)
            }
        ).size)
    }

    @Test
    fun mirrorsNativeScalarOrPerBranchOutputWidthLookup() {
        val scalar = S5ApiFrameProjectionModelTreeIndex.from(tree())
        assertEquals(40, scalar.branch(0).outputWidth)

        val perBranch = S5ApiFrameProjectionModelTreeIndex.from(
            tree(
                branchCount = 2,
                hiddenBranches = 2,
                finalBranches = 2,
                branchOutputWidths = "[40,24]"
            ).let { tree ->
                val root = tree.root.fields.toMutableMap()
                val keys = S5ApiFrameProjectionModelTreeIndex
                val frame = root.toMutableMap()
                val config = (frame[S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION] as S5ModelValue.ObjectValue)
                    .fields.toMutableMap()
                config[keys.BRANCH_OUTPUT_WIDTHS_KEY] =
                    S5ModelValue.ArrayValue(
                        listOf(
                            S5ModelValue.NumberValue(40.0),
                            S5ModelValue.NumberValue(24.0)
                        )
                    )
                frame[S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION] =
                    S5ModelValue.ObjectValue(config)
                S5ModelObjectTree.fromRoot(S5ModelValue.ObjectValue(frame))
            }
        )
        assertEquals(listOf(40, 24), perBranch.branches.map { it.outputWidth })
        assertEquals(listOf(0, 40), perBranch.branches.map { it.outputOffset })
        assertEquals(64, perBranch.outputWidth)
    }

    @Test
    fun rejectsProjectionBranchAndLayerCountMismatches() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameProjectionModelTreeIndex.from(
                tree(branchCount = 2, hiddenBranches = 1, finalBranches = 2)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameProjectionModelTreeIndex.from(
                tree(hiddenLayerCount = 2, hiddenLayersPerBranch = 1)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameProjectionModelTreeIndex.from(
                tree(branchCount = 2, hiddenBranches = 2, finalBranches = 2, branchOutputWidths = "[40]")
            )
        }
    }
}
