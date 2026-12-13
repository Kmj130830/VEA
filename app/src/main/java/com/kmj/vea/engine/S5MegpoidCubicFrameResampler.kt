package com.kmj.vea.engine

import kotlin.math.floor

/**
 * Float-vector resampling recovered from VSM's FUN_18007B170.
 *
 * [step] is the number of source-frame units advanced by each output sample.
 * The native routine uses cubic Hermite interpolation with centered
 * differences where four neighboring samples are available. Its
 * -FLT_MAX sentinel represents an unavailable frame region.
 *
 * This utility is intentionally generic: it does not label its input as F0,
 * pitch, gain, or any other higher-level parameter.
 */
internal object S5MegpoidCubicFrameResampler {
    const val MISSING_SAMPLE: Float = -Float.MAX_VALUE

    /**
     * Reproduces the native output-count rule (llroundf(sourceCount / step))
     * and interpolation/fallback branches for valid positive finite steps.
     */
    fun resample(source: FloatArray, step: Float): FloatArray {
        require(step.isFinite() && step > 0.0f) {
            "Resampling step must be finite and greater than zero."
        }
        if (source.isEmpty()) return FloatArray(0)

        val outputCountAsFloat = source.size.toFloat() / step
        require(outputCountAsFloat.isFinite() && outputCountAsFloat <= Int.MAX_VALUE.toFloat()) {
            "Requested resampled vector is too large."
        }

        // Native llroundf rounds positive half-way cases away from zero.
        val outputCount = floor(outputCountAsFloat.toDouble() + 0.5).toInt()
        if (outputCount <= 0) return FloatArray(0)

        val output = FloatArray(outputCount)
        val lastSourceIndex = source.lastIndex
        val interpolationLastStart = source.size - 3

        for (outputIndex in 0 until outputCount) {
            // Keep the multiply in float32, matching the native float path.
            val sourcePosition = outputIndex.toFloat() * step
            val sourceIndex = floor(sourcePosition.toDouble()).toInt()

            // The native implementation copies the first frame and the
            // final three-frame boundary region without interpolation.
            if (sourceIndex == 0 || sourceIndex >= interpolationLastStart) {
                val safeIndex = sourceIndex.coerceIn(0, lastSourceIndex)
                output[outputIndex] = source[safeIndex]
                continue
            }

            var left = source[sourceIndex]
            var right = source[sourceIndex + 1]

            if (left == MISSING_SAMPLE && right == MISSING_SAMPLE) {
                output[outputIndex] = MISSING_SAMPLE
                continue
            }

            val fraction = sourcePosition - sourceIndex.toFloat()

            if (left == MISSING_SAMPLE) {
                if (fraction <= 0.5f) {
                    output[outputIndex] = MISSING_SAMPLE
                    continue
                }
                left = right
            }

            if (right == MISSING_SAMPLE) {
                if (fraction > 0.5f) {
                    output[outputIndex] = MISSING_SAMPLE
                    continue
                }
                right = left
            }

            var previous = source[sourceIndex - 1]
            var next = source[sourceIndex + 2]
            if (previous == MISSING_SAMPLE) previous = left
            if (next == MISSING_SAMPLE) next = right

            // Centered endpoint tangents, followed by cubic Hermite basis.
            val tangentLeft = (right - previous) * 0.5f
            val tangentRight = (next - left) * 0.5f
            val cubic = ((tangentRight - (right + right)) +
                tangentLeft + left + left)
            val quadratic = ((right * 3.0f - tangentRight) -
                (tangentLeft + tangentLeft) - left * 3.0f)

            // Preserve the native left-associated float32 multiply order.
            val cubicTerm = cubic * fraction * fraction * fraction
            val quadraticTerm = quadratic * fraction * fraction
            output[outputIndex] =
                cubicTerm +
                quadraticTerm +
                tangentLeft * fraction +
                left
        }

        return output
    }
}
