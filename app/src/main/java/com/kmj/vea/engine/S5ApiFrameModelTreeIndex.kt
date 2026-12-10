package com.kmj.vea.engine

/**
 * Exact hashed property keys consumed by the generic S5API frame-state
 * constructor FUN_180060270.
 *
 * FUN_18001acc0 formats four consecutive uint32 words from the native stack
 * buffer as zero-padded, lowercase hexadecimal values. Qword initializers
 * therefore appear in little-endian uint32 order in these strings.
 *
 * These keys identify generic S5API frame-graph objects. They are not claimed
 * to be the names of Megpoid VTB2/VTMG tensors.
 */
object S5ApiFrameModelPropertyKeys {
    /** Nested configuration object read by FUN_180060270 for scalar frame settings. */
    const val FRAME_CONFIGURATION = "3c77d931295c40d4d75d971398fee8a1"

    /** Root object passed to FUN_18001e360 for the initial operator bank. */
    const val INITIAL_OPERATOR_BANK = "932ef94a406f2ac2793fd98a2fe2e008"

    /** Root array of per-stage objects; each element describes one 0x38-byte record. */
    const val STAGE_OBJECT_ARRAY = "60934ffa2a466aa4dea617defa78f36b"

    /** Configuration-node Boolean controlling construction/use of the optional pre-stage operator. */
    const val PRE_STAGE_OPERATOR_ENABLED = "2bda8ad1874fcc22079343164f287567"
    /** Compatibility name retained for existing test/model adapters. */
    const val PRE_STAGE_ENABLED = PRE_STAGE_OPERATOR_ENABLED

    /** Configuration-node width for the parameter-owned auxiliary history matrix. */
    const val AUXILIARY_HISTORY_MATRIX_COLUMN_COUNT = "b959502c5863dab8618aad0a2fd25076"
    /** Compatibility name retained for older callers. */
    const val PRE_STAGE_BASE_INPUT_WIDTH = AUXILIARY_HISTORY_MATRIX_COLUMN_COUNT

    /** Configuration-node row count consumed by FUN_1800656e0. */
    const val AUXILIARY_HISTORY_MATRIX_ROW_COUNT = "b6cb2eef989a98b86bc28bcbaf1cc4d1"

    /** Root value for the optional parameter-owned frame-history matrix. */
    const val AUXILIARY_HISTORY_MATRIX = "084246b66df966440092e15db1a64d20"

    /** Configuration-node final-output vector width consumed by FUN_180076080. */
    const val FINAL_OUTPUT_VECTOR_WIDTH = "731aacbf65e8845bb02f662f0b402053"

    /** Optional root object passed to FUN_18001e360 as the pre-stage operator. */
    const val OPTIONAL_PRE_STAGE_OPERATOR = "72e89ef9aa4547f206cecfa2269de01b"

    /** Object inside each stage passed to FUN_18001e360 for its inner operator array. */
    const val STAGE_INNER_OPERATOR_BANK = "3d8a9ac90f7ac150415ce60a7b3aea38"

    /** Optional object inside a stage passed to FUN_18005e120 for side inputs. */
    const val STAGE_SIDE_INPUTS = "477aa7b96a1e0944307793fdd4f4a96b"

    /** Object inside each stage passed to FUN_18001e360 for the terminal operator. */
    const val STAGE_TERMINAL_OPERATOR = "88f599b6848cb38e980ea3467fbec4b6"
}

/**
 * A typed, pointer-free index over the JSON object tree consumed by
 * FUN_180060270.
 *
 * This class only resolves the property/object hierarchy proven by the x64
 * constructor trace. It deliberately does not infer matrix dimensions,
 * BlockMatrix vtable slots, stage residual vectors, the +0x20 intermediate
 * operator, or any mapping to Megpoid VTB2/VTMG tensor names.
 */
class S5ApiFrameModelTreeIndex private constructor(
    val initialOperatorBankNode: S5ModelValue.ObjectValue,
    stageNodes: List<S5ModelValue.ObjectValue>,
    val optionalPreStageOperatorNode: S5ModelValue.ObjectValue?,
    val auxiliaryHistoryValue: S5ModelValue?,
    val preStageEnabled: Boolean,
    val auxiliaryHistoryMatrixColumnCount: Int,
    val auxiliaryHistoryMatrixRowCount: Int,
    val finalOutputVectorWidth: Int
) {
    val stages: List<StageNode> = stageNodes.mapIndexed { index, stageObject ->
        StageNode(index, stageObject.fields)
    }

    init {
        require(stages.size == stageNodes.size)
    }

    class StageNode internal constructor(
        val index: Int,
        private val fields: Map<String, S5ModelValue>
    ) {
        /** Required object passed to FUN_18001e360 for this stage's inner operators. */
        fun innerOperatorBankNode(): S5ModelValue.ObjectValue =
            requiredObject(
                fields,
                S5ApiFrameModelPropertyKeys.STAGE_INNER_OPERATOR_BANK,
                "stage $index inner operator bank"
            )

        /** Optional object passed to FUN_18005e120 for this stage's side-input rows. */
        fun sideInputNodeOrNull(): S5ModelValue.ObjectValue? =
            optionalObject(
                fields,
                S5ApiFrameModelPropertyKeys.STAGE_SIDE_INPUTS,
                "stage $index side inputs"
            )

        /** Required object passed to FUN_18001e360 for this stage's terminal operator. */
        fun terminalOperatorNode(): S5ModelValue.ObjectValue =
            requiredObject(
                fields,
                S5ApiFrameModelPropertyKeys.STAGE_TERMINAL_OPERATOR,
                "stage $index terminal operator"
            )

        companion object {
            private fun requiredObject(
                fields: Map<String, S5ModelValue>,
                key: String,
                description: String
            ): S5ModelValue.ObjectValue {
                val value = fields[key]
                    ?: throw IllegalArgumentException("Missing $description property '$key'.")
                return try {
                    value.asObject()
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException("$description property '$key' must be an object.", error)
                }
            }

            private fun optionalObject(
                fields: Map<String, S5ModelValue>,
                key: String,
                description: String
            ): S5ModelValue.ObjectValue? {
                val value = fields[key] ?: return null
                if (value is S5ModelValue.NullValue) return null
                return try {
                    value.asObject()
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException("$description property '$key' must be an object or null.", error)
                }
            }
        }
    }

    companion object {
        fun from(tree: S5ModelObjectTree): S5ApiFrameModelTreeIndex {
            val root = tree.root.fields
            val initialOperatorNode = root[S5ApiFrameModelPropertyKeys.INITIAL_OPERATOR_BANK]
                ?: throw IllegalArgumentException(
                    "Missing initial operator bank property " +
                        "'${S5ApiFrameModelPropertyKeys.INITIAL_OPERATOR_BANK}'."
                )
            val initialOperatorObject = try {
                initialOperatorNode.asObject()
            } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException(
                    "Initial operator bank property must be an object.",
                    error
                )
            }

            val stageArrayNode = root[S5ApiFrameModelPropertyKeys.STAGE_OBJECT_ARRAY]
                ?: throw IllegalArgumentException(
                    "Missing frame-stage array property " +
                        "'${S5ApiFrameModelPropertyKeys.STAGE_OBJECT_ARRAY}'."
                )
            val stageArray = try {
                stageArrayNode.asArray()
            } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException("Frame-stage property must be an array.", error)
            }
            val stageNodes = stageArray.mapIndexed { index, value ->
                try {
                    value.asObject()
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException("Frame-stage element $index must be an object.", error)
                }
            }

            val frameConfigurationNode = root[S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION]
                ?: throw IllegalArgumentException(
                    "Missing frame configuration object property " +
                        "'${S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION}'."
                )
            val frameConfiguration = try {
                frameConfigurationNode.asObject().fields
            } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException(
                    "Frame configuration property '${S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION}' must be an object.",
                    error
                )
            }

            val preStageEnabledNode =
                frameConfiguration[S5ApiFrameModelPropertyKeys.PRE_STAGE_OPERATOR_ENABLED]
                    ?: throw IllegalArgumentException(
                        "Missing pre-stage enable property " +
                            "'${S5ApiFrameModelPropertyKeys.PRE_STAGE_OPERATOR_ENABLED}' in the frame configuration object."
                    )
            val preStageEnabled = (preStageEnabledNode as? S5ModelValue.BooleanValue)?.value
                ?: throw IllegalArgumentException("Pre-stage enable property must be a boolean.")

            val auxiliaryColumnCountNode = frameConfiguration[S5ApiFrameModelPropertyKeys.AUXILIARY_HISTORY_MATRIX_COLUMN_COUNT]
                ?: throw IllegalArgumentException(
                    "Missing auxiliary frame-history matrix column-count property " +
                        "'${S5ApiFrameModelPropertyKeys.AUXILIARY_HISTORY_MATRIX_COLUMN_COUNT}'."
                )
            val auxiliaryHistoryMatrixColumnCount = nativeIntegerProperty(
                auxiliaryColumnCountNode,
                S5ApiFrameModelPropertyKeys.AUXILIARY_HISTORY_MATRIX_COLUMN_COUNT
            )
            require(auxiliaryHistoryMatrixColumnCount >= 0) {
                "Auxiliary frame-history matrix column count must be non-negative."
            }

            val auxiliaryRowCountNode = frameConfiguration[S5ApiFrameModelPropertyKeys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT]
                ?: throw IllegalArgumentException(
                    "Missing auxiliary frame-history matrix row-count property " +
                        "'${S5ApiFrameModelPropertyKeys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}'."
                )
            val auxiliaryHistoryMatrixRowCount = nativeIntegerProperty(
                auxiliaryRowCountNode,
                S5ApiFrameModelPropertyKeys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT
            )
            require(auxiliaryHistoryMatrixRowCount >= 0) {
                "Auxiliary frame-history matrix row count must be non-negative."
            }

            val auxiliaryHistoryValue = if (auxiliaryHistoryMatrixColumnCount > 0) {
                require(auxiliaryHistoryMatrixRowCount > 0) {
                    "Auxiliary frame-history row count must be positive when its column count is nonzero."
                }
                root[S5ApiFrameModelPropertyKeys.AUXILIARY_HISTORY_MATRIX]
                    ?: throw IllegalArgumentException(
                        "Missing auxiliary frame-history value " +
                            "'${S5ApiFrameModelPropertyKeys.AUXILIARY_HISTORY_MATRIX}'."
                    )
            } else {
                null
            }

            val outputWidthNode = frameConfiguration[S5ApiFrameModelPropertyKeys.FINAL_OUTPUT_VECTOR_WIDTH]
                ?: throw IllegalArgumentException(
                    "Missing final output vector width property " +
                        "'${S5ApiFrameModelPropertyKeys.FINAL_OUTPUT_VECTOR_WIDTH}'."
                )
            val finalOutputVectorWidth = nativeIntegerProperty(
                outputWidthNode,
                S5ApiFrameModelPropertyKeys.FINAL_OUTPUT_VECTOR_WIDTH
            )
            require(finalOutputVectorWidth > 0) {
                "Final output vector width must be positive."
            }

            val optionalPreStageNode =
                root[S5ApiFrameModelPropertyKeys.OPTIONAL_PRE_STAGE_OPERATOR]
            val optionalPreStageObject = when (optionalPreStageNode) {
                null, is S5ModelValue.NullValue -> null
                else -> try {
                    optionalPreStageNode.asObject()
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException(
                        "Optional pre-stage operator property must be an object or null.",
                        error
                    )
                }
            }

            require(!preStageEnabled || optionalPreStageObject != null) {
                "Pre-stage mode is enabled but the optional pre-stage operator object is missing."
            }

            return S5ApiFrameModelTreeIndex(
                initialOperatorBankNode = initialOperatorObject,
                stageNodes = stageNodes,
                optionalPreStageOperatorNode = optionalPreStageObject,
                auxiliaryHistoryValue = auxiliaryHistoryValue,
                preStageEnabled = preStageEnabled,
                auxiliaryHistoryMatrixColumnCount = auxiliaryHistoryMatrixColumnCount,
                auxiliaryHistoryMatrixRowCount = auxiliaryHistoryMatrixRowCount,
                finalOutputVectorWidth = finalOutputVectorWidth
            )
        }
        /**
         * Mirrors FUN_180047990: accept a number or an array whose first
         * element is numeric, then truncate the finite double toward zero.
         */
        private fun nativeIntegerProperty(value: S5ModelValue, key: String): Int {
            val numeric = when (value) {
                is S5ModelValue.NumberValue -> value.value
                is S5ModelValue.ArrayValue -> {
                    val first = value.values.firstOrNull()
                        ?: throw IllegalArgumentException("Numeric property '$key' must not be empty.")
                    val number = first as? S5ModelValue.NumberValue
                        ?: throw IllegalArgumentException("Numeric property '$key' element zero must be a number.")
                    number.value
                }
                else -> throw IllegalArgumentException("Numeric property '$key' must be a number or numeric array.")
            }
            require(numeric.isFinite() && numeric >= Int.MIN_VALUE.toDouble() && numeric <= Int.MAX_VALUE.toDouble()) {
                "Numeric property '$key' is outside the supported Int range."
            }
            return numeric.toInt()
        }

    }
}
