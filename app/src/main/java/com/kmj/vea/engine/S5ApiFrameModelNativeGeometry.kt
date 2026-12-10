package com.kmj.vea.engine

/**
 * Explicit dimensions read by FUN_180060270 from the nested frame
 * configuration object. These values are kept separate from tensor
 * element counts: native callers supply them to FUN_18001e360.
 */
data class S5ApiFrameModelNativeGeometry(
    val initialOperatorCount: Int,
    val initialInputFeatureWidths: List<Int>,
    val channelCount: Int,
    val innerOperatorCount: Int,
    val finalOutputVectorWidth: Int
) {
    init {
        require(initialOperatorCount > 0)
        require(initialInputFeatureWidths.size == initialOperatorCount)
        require(initialInputFeatureWidths.all { it > 0 })
        require(channelCount > 0)
        require(innerOperatorCount > 0)
        require(finalOutputVectorWidth > 0)
    }

    companion object {
        const val INITIAL_OPERATOR_COUNT_KEY = "f5a8f96b087be933c25ed0df6f1b1566"
        const val INITIAL_INPUT_FEATURE_WIDTHS_KEY = "3fecf2d78547692b4157889e04a498f0"
        const val CHANNEL_COUNT_KEY = "247e226db757c8012220030394d22b2e"
        const val INNER_OPERATOR_COUNT_KEY = "3827675def4928c64aed78f71571ae53"

        fun from(frameModelTree: S5ModelObjectTree): S5ApiFrameModelNativeGeometry {
            val frameRoot = frameModelTree.root.fields
            val configValue = frameRoot[S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION]
                ?: throw IllegalArgumentException(
                    "Missing native frame configuration object " +
                        "'${S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION}'."
                )
            val config = try {
                configValue.asObject().fields
            } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException(
                    "Native frame configuration must be an object.",
                    error
                )
            }

            val initialCount = readInteger(config, INITIAL_OPERATOR_COUNT_KEY)
            require(initialCount > 0) {
                "Native initial operator count must be positive."
            }
            val inputWidths = readIntegerVector(
                config = config,
                key = INITIAL_INPUT_FEATURE_WIDTHS_KEY,
                expectedCount = initialCount
            )
            val channels = readInteger(config, CHANNEL_COUNT_KEY)
            val innerCount = readInteger(config, INNER_OPERATOR_COUNT_KEY)
            val outputWidth = readInteger(
                config,
                S5ApiFrameModelPropertyKeys.FINAL_OUTPUT_VECTOR_WIDTH
            )
            return S5ApiFrameModelNativeGeometry(
                initialOperatorCount = initialCount,
                initialInputFeatureWidths = inputWidths,
                channelCount = channels,
                innerOperatorCount = innerCount,
                finalOutputVectorWidth = outputWidth
            )
        }

        private fun readInteger(fields: Map<String, S5ModelValue>, key: String): Int {
            val value = fields[key]
                ?: throw IllegalArgumentException("Missing native frame geometry property '$key'.")
            val number = when (value) {
                is S5ModelValue.NumberValue -> value.value
                is S5ModelValue.ArrayValue -> {
                    val first = value.values.firstOrNull()
                        ?: throw IllegalArgumentException(
                            "Native frame geometry property '$key' must not be an empty array."
                        )
                    (first as? S5ModelValue.NumberValue)?.value
                        ?: throw IllegalArgumentException(
                            "Native frame geometry property '$key' element zero must be numeric."
                        )
                }
                else -> throw IllegalArgumentException(
                    "Native frame geometry property '$key' must be numeric."
                )
            }
            require(number.isFinite() &&
                number >= Int.MIN_VALUE.toDouble() &&
                number <= Int.MAX_VALUE.toDouble()) {
                "Native frame geometry property '$key' is outside the supported Int range."
            }
            return number.toInt()
        }

        private fun readIntegerVector(
            config: Map<String, S5ModelValue>,
            key: String,
            expectedCount: Int
        ): List<Int> {
            val value = config[key]
                ?: throw IllegalArgumentException(
                    "Missing initial input-width property '$key'."
                )
            val values = when (value) {
                is S5ModelValue.NumberValue -> {
                    require(expectedCount == 1) {
                        "Scalar initial input width is valid only for one initial operator."
                    }
                    listOf(value.value)
                }
                is S5ModelValue.ArrayValue -> {
                    require(value.values.size == expectedCount) {
                        "Initial input-width count does not match native initial operator count."
                    }
                    value.values.mapIndexed { index, item ->
                        (item as? S5ModelValue.NumberValue)?.value
                            ?: throw IllegalArgumentException(
                                "Initial input width at index $index must be numeric."
                            )
                    }
                }
                else -> throw IllegalArgumentException(
                    "Initial input widths must be a number or numeric array."
                )
            }
            return values.mapIndexed { index, number ->
                require(number.isFinite() &&
                    number >= Int.MIN_VALUE.toDouble() &&
                    number <= Int.MAX_VALUE.toDouble()) {
                    "Initial input width at index $index is outside the supported Int range."
                }
                number.toInt().also {
                    require(it > 0) { "Initial input width at index $index must be positive." }
                }
            }
        }
    }
}
