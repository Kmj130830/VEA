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
    val stageDelaySteps: List<Int>,
    val finalOutputVectorWidth: Int
) {
    /**
     * Builds the native circular-history layout from the exact frame-state
     * dimensions. This model currently exposes one initial input width; a
     * heterogeneous initial-width bank is rejected rather than coerced.
     */
    fun createHistoryWorkspaceLayout(): S5ApiFrameHistoryWorkspaceLayout {
        val inputWidths = initialInputFeatureWidths.distinct()
        require(inputWidths.size == 1) {
            "Native history ring width is ambiguous for heterogeneous initial operator inputs."
        }
        return S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = inputWidths.single(),
            initialOperatorCount = initialOperatorCount,
            stageChannels = channelCount,
            stageInnerOperatorCount = innerOperatorCount,
            stageDelaySteps = stageDelaySteps.toIntArray()
        )
    }

    /**
     * Native timed-phone path appends exactly four timing/control scalars
     * after the event-owned phone feature row. This derived width is valid
     * only for a single shared initial input width.
     */
    val timedPhoneEventFeatureWidth: Int
        get() {
            require(initialInputFeatureWidths.distinct().size == 1) {
                "Timed-phone input width is ambiguous for heterogeneous initial operators."
            }
            val width = initialInputFeatureWidths.single() -
                S5ApiFrameTimingControlFeatureBuilder.SUFFIX_FEATURE_COUNT
            require(width > 0) {
                "Native initial input width is too small for the timed-phone control suffix."
            }
            return width
        }

    init {
        require(initialOperatorCount > 0)
        require(initialInputFeatureWidths.size == initialOperatorCount)
        require(initialInputFeatureWidths.all { it > 0 })
        require(channelCount > 0)
        require(innerOperatorCount > 0)
        require(stageDelaySteps.isNotEmpty())
        require(stageDelaySteps.all { it >= 0 })
        require(finalOutputVectorWidth > 0)
    }

    companion object {
        const val INITIAL_OPERATOR_COUNT_KEY = "d6f52caa5c990030910b22e4bf83fdd3"
        const val INITIAL_INPUT_FEATURE_WIDTHS_KEY = "3fecf2d78547692b4157889e04a498f0"
        const val CHANNEL_COUNT_KEY = "247e226db757c8012220030394d22b2e"
        const val INNER_OPERATOR_COUNT_KEY = "3827675def4928c64aed78f71571ae53"
        const val STAGE_DELAY_STEPS_KEY = "b028f94998d330bc643746f7a453feed"

        fun from(
            frameModelTree: S5ModelObjectTree,
            tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
        ): S5ApiFrameModelNativeGeometry {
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
                expectedCount = initialCount,
                tensorDecoder = tensorDecoder
            )
            val channels = readInteger(config, CHANNEL_COUNT_KEY)
            val innerCount = readInteger(config, INNER_OPERATOR_COUNT_KEY)
            val stageNodes = (frameRoot[S5ApiFrameModelPropertyKeys.STAGE_OBJECT_ARRAY]
                ?: throw IllegalArgumentException(
                    "Missing native frame-stage array property " +
                        "${S5ApiFrameModelPropertyKeys.STAGE_OBJECT_ARRAY}."
                )).asArray()
            require(stageNodes.isNotEmpty()) {
                "Native frame model must contain at least one stage."
            }
            val stageDelays = readIntegerVector(
                config = config,
                key = STAGE_DELAY_STEPS_KEY,
                expectedCount = stageNodes.size,
                tensorDecoder = tensorDecoder
            )
            require(stageDelays.all { it >= 0 }) {
                "Native stage history delay values must be non-negative."
            }
            val outputWidth = readInteger(
                config,
                S5ApiFrameModelPropertyKeys.FINAL_OUTPUT_VECTOR_WIDTH
            )
            return S5ApiFrameModelNativeGeometry(
                initialOperatorCount = initialCount,
                initialInputFeatureWidths = inputWidths,
                channelCount = channels,
                innerOperatorCount = innerCount,
                stageDelaySteps = stageDelays,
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
            expectedCount: Int,
            tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
        ): List<Int> {
            val value = config[key]
                ?: throw IllegalArgumentException(
                    "Missing initial input-width property '$key'."
                )
            val values = when (value) {
                is S5ModelValue.NumberValue -> {
                    require(expectedCount == 1) {
                        "Scalar geometry value is valid only for one native entry."
                    }
                    listOf(value.value)
                }
                is S5ModelValue.ArrayValue -> {
                    require(value.values.size == expectedCount) {
                        "Native geometry vector length does not match its descriptor count."
                    }
                    value.values.mapIndexed { index, item ->
                        (item as? S5ModelValue.NumberValue)?.value
                            ?: throw IllegalArgumentException(
                                "Native geometry vector element $index must be numeric."
                            )
                    }
                }
                is S5ModelValue.StringValue -> {
                    require(value.value.startsWith("*S32")) {
                        "Packed native integer vector '$key' must use the *S32 marker."
                    }
                    val decoded = tensorDecoder.decodeInt32Array(value.value)
                    require(decoded.size == expectedCount) {
                        "Packed native integer vector '$key' has ${decoded.size} entries; expected $expectedCount."
                    }
                    decoded.map(Int::toDouble)
                }
                else -> throw IllegalArgumentException(
                    "Native geometry vector '$key' must be numeric, an array, or a packed *S32 vector."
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
