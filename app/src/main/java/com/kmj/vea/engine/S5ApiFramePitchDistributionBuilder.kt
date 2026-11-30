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
        validateGrid(
            distributionWidth = distributionWidth,
            minimumFrequencyHz = minimumFrequencyHz,
            maximumFrequencyHz = maximumFrequencyHz
        )
        return buildValidatedRow(
            distributionWidth = distributionWidth,
            minimumFrequencyHz = minimumFrequencyHz,
            maximumFrequencyHz = maximumFrequencyHz,
            fundamentalFrequencyHz = fundamentalFrequencyHz
        )
    }

    /**
     * Builds consecutive native pitch rows in flattened [frame][pitchBin]
     * order. This mirrors the caller loop that fills one pitch distribution
     * for every output position before the per-frame frame graph runs.
     */
    fun buildFrameMajor(
        fundamentalFrequencyHzByFrame: FloatArray,
        distributionWidth: Int,
        minimumFrequencyHz: Float,
        maximumFrequencyHz: Float
    ): FloatArray {
        validateGrid(
            distributionWidth = distributionWidth,
            minimumFrequencyHz = minimumFrequencyHz,
            maximumFrequencyHz = maximumFrequencyHz
        )
        require(fundamentalFrequencyHzByFrame.all { it.isFinite() }) {
            "Native fundamental-frequency track contains a non-finite value."
        }
        val outputCount = fundamentalFrequencyHzByFrame.size.toLong() *
            distributionWidth.toLong()
        require(outputCount <= Int.MAX_VALUE.toLong()) {
            "Pitch-distribution frame matrix exceeds the Kotlin array limit."
        }
        val output = FloatArray(outputCount.toInt())
        for (frame in fundamentalFrequencyHzByFrame.indices) {
            val row = buildValidatedRow(
                distributionWidth = distributionWidth,
                minimumFrequencyHz = minimumFrequencyHz,
                maximumFrequencyHz = maximumFrequencyHz,
                fundamentalFrequencyHz = fundamentalFrequencyHzByFrame[frame]
            )
            row.copyInto(output, destinationOffset = frame * distributionWidth)
        }
        return output
    }

    private fun validateGrid(
        distributionWidth: Int,
        minimumFrequencyHz: Float,
        maximumFrequencyHz: Float
    ) {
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
        require((maximumFrequencyHz - minimumFrequencyHz).isFinite()) {
            "Native pitch-frequency range exceeds float32 arithmetic."
        }
    }

    private fun buildValidatedRow(
        distributionWidth: Int,
        minimumFrequencyHz: Float,
        maximumFrequencyHz: Float,
        fundamentalFrequencyHz: Float
    ): FloatArray {
        require(fundamentalFrequencyHz.isFinite()) {
            "Native fundamental frequency must be finite."
        }
        val frequencyRange = maximumFrequencyHz - minimumFrequencyHz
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
