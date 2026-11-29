package com.kmj.vea.engine

/**
 * Final elementwise activation applied by FUN_180076080 after the ordered
 * stage/terminal sweep has produced the caller's output vector.
 *
 * This is separate from each 0x38-byte stage's internal sigmoid(x)*tanh(x)
 * activation. The final activation is selected by enclosing state flags:
 * state[0x3c] == 1 selects the native fast-exp tanh form; otherwise the
 * output uses leaky-ReLU with slope 0.01. When state[0x3f] is nonzero, that
 * leaky-ReLU output is capped at 4.0.
 */
enum class S5ApiFramePostStageActivation {
    NATIVE_TANH,
    LEAKY_RELU_001,
    LEAKY_RELU_001_CAP_4;

    fun apply(input: FloatArray): FloatArray {
        require(input.all { it.isFinite() }) {
            "Post-stage activation input contains a non-finite value."
        }
        return FloatArray(input.size) { index ->
            val value = input[index]
            when (this) {
                NATIVE_TANH -> S5ApiFrameMath.nativeTanh(value)
                LEAKY_RELU_001 -> if (value < 0f) value * LEAKY_SLOPE else value
                LEAKY_RELU_001_CAP_4 -> {
                    val activated = if (value < 0f) value * LEAKY_SLOPE else value
                    if (activated > POSITIVE_CAP) POSITIVE_CAP else activated
                }
            }
        }.also { output ->
            require(output.all { it.isFinite() }) {
                "Post-stage activation produced a non-finite value."
            }
        }
    }

    companion object {
        const val LEAKY_SLOPE = 0.01f
        const val POSITIVE_CAP = 4f

        /**
         * Maps the recovered enclosing-state fields to the final mode:
         * native execution mode at state[0], and upper-cap flag at state[0x3f].
         * The clamp flag is ignored when mode 1 selects native tanh.
         */
        fun fromNativeStateFlags(
            tanhModeSelector: Int,
            capLeakyReluAtFour: Boolean
        ): S5ApiFramePostStageActivation = when {
            tanhModeSelector == 1 -> NATIVE_TANH
            capLeakyReluAtFour -> LEAKY_RELU_001_CAP_4
            else -> LEAKY_RELU_001
        }
    }
}
