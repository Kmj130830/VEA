package com.kmj.vea.engine

import kotlin.math.exp

/**
 * Builds the native S5API frame pitch-distribution tail observed in
 * Func_417eec3e before it calls FUN_18003e920.
 *
 * Native state supplies:
 * - distributionWidth: number of pitch features;
 * - minimumFrequencyHz / maximumFrequencyHz: lower and upper grid bounds;
 * - fundamentalFrequencyHz: the current interpolated F0 value.
 *
 * The grid is lower-inclusive and upper-exclusive:
 *
 *   frequency[i] = minimum + i * (maximum - minimum) / distributionWidth
 *
 * Each feature uses the native float32 operation order:
 *
 *   frequency = ((i * (maximum - minimum)) / width) + minimum
 *   numerator = exp(-((frequency - F0) * (frequency - F0)) / 20000)
 *   feature = (numerator / 250.66283) / (exp(0) / 250.66283)
 *
 * The denominator is constant for all bins. The normalization does not
 * perform a sum normalization or softmax. The explicit divide order is kept
 * to match native float32 rounding more closely.
 */
object S5ApiFramePitchDistributionBuilder {
    fun build(
        distributionWidth: Int,
        minimumFrequencyHz: Float,
        maximumFrequencyHz: Float,
        fundamentalFrequencyHz: Float
    ): FloatArray {
        require(distributionWidth > 0) {
            "Native pitch distribution width must be positive."
        }
        require(minimumFrequencyHz.isFinite()) {
            "Native minimum pitch frequency must be finite."
        }
        require(maximumFrequencyHz.isFinite() &&
            maximumFrequencyHz > minimumFrequencyHz) {
            "Native maximum pitch frequency must be finite and greater than the minimum."
        }
        require(fundamentalFrequencyHz.isFinite()) {
            "Native fundamental frequency must be finite."
        }

        val frequencyRange = maximumFrequencyHz - minimumFrequencyHz
        require(frequencyRange.isFinite()) {
            "Native pitch-frequency range exceeds float32 arithmetic."
        }
        val normalization = NATIVE_GAUSSIAN_NORMALIZATION
        val baseline = exp(-0.0f) / normalization
        val widthAsFloat = distributionWidth.toFloat()
        val result = FloatArray(distributionWidth) { index ->
            val frequency =
                ((index.toFloat() * frequencyRange) / widthAsFloat) + minimumFrequencyHz
            val difference = frequency - fundamentalFrequencyHz
            val numerator =
                exp(-(difference * difference) / GAUSSIAN_VARIANCE_SCALE)
            (numerator / normalization) / baseline
        }
        require(result.all { it.isFinite() }) {
            "Native pitch distribution produced a non-finite feature."
        }
        return result
    }

    const val GAUSSIAN_VARIANCE_SCALE = 20000f
    const val NATIVE_GAUSSIAN_NORMALIZATION = 250.66283f
}
