package com.kmj.vea.engine

/**
 * Model-owned inputs to the conditional excitation-FFT gate in FUN_1800C7AD0.
 *
 * The full native predicate also checks render-root debug/file state
 * (+0x8B0, +0x36C8/+0x36C9 and +0x3700/+0x3708). Those mutable fields are
 * not voicebank model options and are deliberately excluded from this type.
 */
internal data class S5MegpoidNativeFftGateModelOptions(
    val renderMode3400: Int,
    val flag8B9: Boolean,
    val flag8BB: Boolean
) {
    /** First, model-only part of the native skip predicate; not the full gate. */
    val modelFieldsAllowFftSkip: Boolean
        get() = renderMode3400 >= 2 && !flag8B9 && !flag8BB

    companion object {
        private const val RENDER_MODE_KEY = "f4e011d914c8e2b43b6001d3b1b25d61"
        private const val FLAG_8B9_KEY = "cbd2fdc974d29ff082731867aaf987ef"
        private const val FLAG_8BB_KEY = "c66fd316423b92858a57f3d97e637544"

        val DEFAULT = S5MegpoidNativeFftGateModelOptions(
            renderMode3400 = 0,
            flag8B9 = false,
            flag8BB = false
        )

        /**
         * Reads only the three exact direct properties consumed by
         * FUN_1800CED10. Missing values use its observed defaults; wrong JSON
         * types fail rather than silently choosing a render branch.
         */
        fun fromRuntimeOptionsTree(tree: S5ModelObjectTree): S5MegpoidNativeFftGateModelOptions {
            // FUN_1800B6A20 accepts bool/int/uint/double JSON nodes and
            // casts numeric values to int32 (double values truncate toward zero).
            val mode = when (val value = tree.findByLookupKey(RENDER_MODE_KEY)) {
                null -> DEFAULT.renderMode3400
                is S5ModelValue.BooleanValue -> if (value.value) 1 else 0
                is S5ModelValue.NumberValue -> {
                    require(value.value.isFinite() &&
                        value.value >= Int.MIN_VALUE.toDouble() &&
                        value.value <= Int.MAX_VALUE.toDouble()) {
                        "Native render mode option must fit int32."
                    }
                    value.value.toInt()
                }
                else -> throw IllegalArgumentException(
                    "Native render mode option must be a boolean or number."
                )
            }

            fun readBoolean(key: String, fallback: Boolean): Boolean =
                when (val value = tree.findByLookupKey(key)) {
                    null -> fallback
                    is S5ModelValue.BooleanValue -> value.value
                    else -> throw IllegalArgumentException(
                        "Native render option '$key' must be a JSON boolean."
                    )
                }

            return S5MegpoidNativeFftGateModelOptions(
                renderMode3400 = mode,
                flag8B9 = readBoolean(FLAG_8B9_KEY, DEFAULT.flag8B9),
                flag8BB = readBoolean(FLAG_8BB_KEY, DEFAULT.flag8BB)
            )
        }
    }
}
