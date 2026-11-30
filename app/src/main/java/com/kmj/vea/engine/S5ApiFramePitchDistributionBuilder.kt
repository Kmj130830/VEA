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
 * Each feature is a Gaussian response:
 *
 *   exp(-(frequency[i] - F0)^2 / 20000)
 *
 * The decompiled native expression divides both numerator and denominator by
 * 250.66283, with the denominator evaluated at exp(0) = 1. It therefore
 * reduces to the Gaussian above. It is not sum-normalized or softmaxed.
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
        val frequencyStep = frequencyRange / distributionWidth.toFloat()
        val result = FloatArray(distributionWidth) { index ->
            val frequency = minimumFrequencyHz + index.toFloat() * frequencyStep
            val difference = frequency - fundamentalFrequencyHz
            exp(-(difference * difference) / GAUSSIAN_VARIANCE_SCALE)
        }
        require(result.all { it.isFinite() }) {
            "Native pitch distribution produced a non-finite feature."
        }
        return result
    }

    const val GAUSSIAN_VARIANCE_SCALE = 20000f
}
