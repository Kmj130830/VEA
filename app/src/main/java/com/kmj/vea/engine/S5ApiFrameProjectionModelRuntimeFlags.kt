package com.kmj.vea.engine

/**
 * The native projection activation fields populated by FUN_180060270.
 *
 * FUN_180060270 compares the two selected option strings against the native
 * default/alternate tokens, writing:
 * - descriptor +0xF4: 1 for TANH, 2 for the alternate/leaky-ReLU mode;
 * - descriptor +0xF8: 1 only for the alternate final-tanh token, otherwise 0.
 *
 * The +0xFC clamp flag is param_4 from the caller and is intentionally not
 * read from this model tree.
 */
data class S5ApiFrameProjectionModelRuntimeFlags(
    val nativeHiddenActivationMode: Int,
    val hiddenActivation: S5ApiFrameHiddenActivation,
    val finalTanhEnabled: Boolean
) {
    companion object {
        const val HIDDEN_ACTIVATION_OPTION_KEY = "dbb1623d192b09838da1a3ff649ce650"
        const val FINAL_TANH_OPTION_KEY = "d34c7bf42043b58d4eb5483d8d325020"

        const val DEFAULT_OPTION_TOKEN = "8a8d5b352266bf85b49ce7ad682a1149"
        const val ALTERNATE_OPTION_TOKEN = "34ba56d070398e5067f8b00947e4595a"

        fun from(frameModelTree: S5ModelObjectTree): S5ApiFrameProjectionModelRuntimeFlags {
            val configNode = frameModelTree.root.fields[S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION]
                ?: throw IllegalArgumentException(
                    "Missing projection frame configuration object " +
                        "'${S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION}'."
                )
            val config = try {
                configNode.asObject().fields
            } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException(
                    "Projection frame configuration must be an object.",
                    error
                )
            }

            val hiddenToken = requiredString(config, HIDDEN_ACTIVATION_OPTION_KEY)
            val finalToken = requiredString(config, FINAL_TANH_OPTION_KEY)

            val hiddenMode = when (hiddenToken) {
                DEFAULT_OPTION_TOKEN -> 1
                ALTERNATE_OPTION_TOKEN -> 2
                else -> 0
            }
            val finalTanh = finalToken == ALTERNATE_OPTION_TOKEN

            return S5ApiFrameProjectionModelRuntimeFlags(
                nativeHiddenActivationMode = hiddenMode,
                hiddenActivation = if (hiddenMode == 1) {
                    S5ApiFrameHiddenActivation.TANH
                } else {
                    S5ApiFrameHiddenActivation.LEAKY_RELU
                },
                finalTanhEnabled = finalTanh
            )
        }

        private fun requiredString(fields: Map<String, S5ModelValue>, key: String): String {
            val value = fields[key]
                ?: throw IllegalArgumentException("Missing projection option property '$key'.")
            return (value as? S5ModelValue.StringValue)?.value
                ?: throw IllegalArgumentException("Projection option property '$key' must be a string.")
        }
    }
}
