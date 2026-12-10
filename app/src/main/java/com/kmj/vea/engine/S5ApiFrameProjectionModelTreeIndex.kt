package com.kmj.vea.engine

/**
 * One branch of the native FUN_180077520 projection table.
 * The hidden layers are ordered exactly as their nested JSON array.
 */
data class S5ApiFrameProjectionBranchIndex(
    val branchIndex: Int,
    val hiddenLayers: List<S5ApiFrameOperatorTensorIndex>,
    val finalOperator: S5ApiFrameOperatorTensorIndex,
    val outputWidth: Int,
    val outputOffset: Int
)

/**
 * Typed view of the two projection tables constructed by FUN_180060270:
 *
 * - root ED68...: branch -> hidden-layer -> 96E... -> weight/bias
 * - root A3E0...: branch -> weight/bias
 *
 * The constructor also supplies the input/hidden/output widths and the
 * branch/layer counts through the nested frame configuration object.
 */
class S5ApiFrameProjectionModelTreeIndex private constructor(
    val branchCount: Int,
    val hiddenLayerCount: Int,
    val hiddenWidth: Int,
    val hiddenInputWidth: Int,
    branches: List<S5ApiFrameProjectionBranchIndex>
) {
    val branches: List<S5ApiFrameProjectionBranchIndex> = branches.toList()
    val outputWidth: Int
        get() = branches.last().let { it.outputOffset + it.outputWidth }

    init {
        require(branchCount > 0)
        require(hiddenLayerCount > 0)
        require(hiddenWidth > 0 && hiddenInputWidth > 0)
        require(this.branches.size == branchCount)
        require(this.branches.map { it.branchIndex } == branches.indices.toList())
        require(this.branches.first().outputOffset == 0)
        require(this.branches.zipWithNext().all { (a, b) ->
            a.outputOffset + a.outputWidth == b.outputOffset
        })
    }

    fun branch(index: Int): S5ApiFrameProjectionBranchIndex {
        require(index in branches.indices) {
            "Projection branch $index is outside [0, $branchCount)."
        }
        return branches[index]
    }

    companion object {
        const val BRANCH_COUNT_KEY = "f5a8f96b087be933c25ed0df6f1b1566"
        const val HIDDEN_LAYER_COUNT_KEY = "dfb5fc99ff5b487e35431750689b3718"
        const val HIDDEN_WIDTH_KEY = "04e791255e4f622a1d566c5e33d4b8c0"
        const val BRANCH_OUTPUT_WIDTHS_KEY = "2aff5930df33d03ad1f33c3091886f13"

        const val HIDDEN_PROJECTION_TABLE_KEY = "ed68c4c9013230e898fe12529dc1a63e"
        const val HIDDEN_LAYER_OPERATOR_KEY = "96e855e8076802b01546388bf18cd3c8"
        const val FINAL_PROJECTION_TABLE_KEY = "a3e0d41f3cb9977373f3e0fd64b59617"

        fun from(frameModelTree: S5ModelObjectTree): S5ApiFrameProjectionModelTreeIndex {
            val root = frameModelTree.root.fields
            val configValue = root[S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION]
                ?: throw IllegalArgumentException(
                    "Missing native frame configuration object " +
                        "'${S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION}'."
                )
            val config = try {
                configValue.asObject().fields
            } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException("Native frame configuration must be an object.", error)
            }

            val branchCount = readInteger(config, BRANCH_COUNT_KEY)
            val hiddenLayerCount = readInteger(config, HIDDEN_LAYER_COUNT_KEY)
            val hiddenWidth = readInteger(config, HIDDEN_WIDTH_KEY)
            val hiddenInputWidth = readInteger(
                config,
                S5ApiFrameModelPropertyKeys.FINAL_OUTPUT_VECTOR_WIDTH
            )
            require(branchCount > 0 && hiddenLayerCount > 0) {
                "Native projection branch and hidden-layer counts must be positive."
            }

            val hiddenTable = requiredArray(root, HIDDEN_PROJECTION_TABLE_KEY)
            val finalTable = requiredArray(root, FINAL_PROJECTION_TABLE_KEY)
            require(hiddenTable.values.size == branchCount) {
                "Native hidden projection table has ${hiddenTable.values.size} branches; expected $branchCount."
            }
            require(finalTable.values.size == branchCount) {
                "Native final projection table has ${finalTable.values.size} branches; expected $branchCount."
            }

            var outputOffset = 0
            val branches = List(branchCount) { branchIndex ->
                val branchLayers = try {
                    hiddenTable.values[branchIndex].asArray()
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException(
                        "Hidden projection branch $branchIndex must be a layer array.",
                        error
                    )
                }
                require(branchLayers.values.size == hiddenLayerCount) {
                    "Hidden projection branch $branchIndex has ${branchLayers.values.size} layers; " +
                        "expected $hiddenLayerCount."
                }

                val hiddenLayers = branchLayers.values.mapIndexed { layerIndex, layerContainer ->
                    val layerObject = try {
                        layerContainer.asObject().fields
                    } catch (error: IllegalArgumentException) {
                        throw IllegalArgumentException(
                            "Hidden projection branch $branchIndex layer $layerIndex must be an object.",
                            error
                        )
                    }
                    val operatorValue = layerObject[HIDDEN_LAYER_OPERATOR_KEY]
                        ?: throw IllegalArgumentException(
                            "Hidden projection branch $branchIndex layer $layerIndex is missing " +
                                "operator property '$HIDDEN_LAYER_OPERATOR_KEY'."
                        )
                    val operatorObject = try {
                        operatorValue.asObject()
                    } catch (error: IllegalArgumentException) {
                        throw IllegalArgumentException(
                            "Hidden projection branch $branchIndex layer $layerIndex operator must be an object.",
                            error
                        )
                    }
                    S5ApiFrameOperatorTensorIndex.from(operatorObject)
                }

                val finalObject = try {
                    finalTable.values[branchIndex].asObject()
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException(
                        "Final projection branch $branchIndex must be an operator object.",
                        error
                    )
                }
                val finalOperator = S5ApiFrameOperatorTensorIndex.from(finalObject)
                val outputWidth = readIndexedInteger(
                    config = config,
                    key = BRANCH_OUTPUT_WIDTHS_KEY,
                    index = branchIndex,
                    expectedCount = branchCount
                )
                require(outputWidth > 0) {
                    "Final projection branch $branchIndex output width must be positive."
                }
                val branch = S5ApiFrameProjectionBranchIndex(
                    branchIndex = branchIndex,
                    hiddenLayers = hiddenLayers,
                    finalOperator = finalOperator,
                    outputWidth = outputWidth,
                    outputOffset = outputOffset
                )
                outputOffset = Math.addExact(outputOffset, outputWidth)
                branch
            }

            return S5ApiFrameProjectionModelTreeIndex(
                branchCount = branchCount,
                hiddenLayerCount = hiddenLayerCount,
                hiddenWidth = hiddenWidth,
                hiddenInputWidth = hiddenInputWidth,
                branches = branches
            )
        }

        private fun requiredArray(
            fields: Map<String, S5ModelValue>,
            key: String
        ): S5ModelValue.ArrayValue {
            val value = fields[key]
                ?: throw IllegalArgumentException("Missing native projection table '$key'.")
            return try {
                value.asArray()
            } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException("Native projection table '$key' must be an array.", error)
            }
        }

        private fun readInteger(fields: Map<String, S5ModelValue>, key: String): Int {
            val value = fields[key]
                ?: throw IllegalArgumentException("Missing native projection geometry property '$key'.")
            val number = when (value) {
                is S5ModelValue.NumberValue -> value.value
                is S5ModelValue.ArrayValue -> {
                    val first = value.values.firstOrNull()
                        ?: throw IllegalArgumentException(
                            "Native projection geometry property '$key' must not be an empty array."
                        )
                    (first as? S5ModelValue.NumberValue)?.value
                        ?: throw IllegalArgumentException(
                            "Native projection geometry property '$key' element zero must be numeric."
                        )
                }
                else -> throw IllegalArgumentException(
                    "Native projection geometry property '$key' must be numeric or a numeric array."
                )
            }
            require(number.isFinite() &&
                number >= Int.MIN_VALUE.toDouble() &&
                number <= Int.MAX_VALUE.toDouble()) {
                "Native projection geometry property '$key' is outside the supported Int range."
            }
            return number.toInt()
        }

        /** Mirrors FUN_180047820: a scalar is used directly; an array is indexed by branch. */
        private fun readIndexedInteger(
            config: Map<String, S5ModelValue>,
            key: String,
            index: Int,
            expectedCount: Int
        ): Int {
            val value = config[key]
                ?: throw IllegalArgumentException("Missing native branch output-width property '$key'.")
            val number = when (value) {
                is S5ModelValue.NumberValue -> value.value
                is S5ModelValue.ArrayValue -> {
                    require(value.values.size == expectedCount) {
                        "Native branch output-width array has ${value.values.size} entries; expected $expectedCount."
                    }
                    val entry = value.values[index]
                    (entry as? S5ModelValue.NumberValue)?.value
                        ?: throw IllegalArgumentException(
                            "Native branch output width at index $index must be numeric."
                        )
                }
                else -> throw IllegalArgumentException(
                    "Native branch output-width property '$key' must be numeric or a numeric array."
                )
            }
            require(number.isFinite() &&
                number >= Int.MIN_VALUE.toDouble() &&
                number <= Int.MAX_VALUE.toDouble()) {
                "Native branch output width at index $index is outside the supported Int range."
            }
            return number.toInt()
        }
    }
}
