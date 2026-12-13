package com.kmj.vea.engine

import kotlin.math.abs
import kotlin.math.sin

/**
 * Static port of the range classifier recovered from FUN_180146FE0.
 *
 * It builds a sine reference over an inclusive source-frame interval,
 * derives an absolute-amplitude ratio, then (for ratios in [6,600])
 * replaces interior reference samples with normalized residuals and counts
 * samples whose absolute residual is at least one.
 *
 * The result deliberately uses neutral terminology. The native structure's
 * flag is a numerical shape classification; this code does not name it as
 * vibrato, modulation, or any other UI feature.
 */
internal object S5MegpoidSineSegmentClassifier {
    const val MINIMUM_FRAME_SPAN = 9
    const val MAXIMUM_FRAME_SPAN = 144
    const val MINIMUM_AMPLITUDE_RATIO = 6.0f
    const val MAXIMUM_AMPLITUDE_RATIO = 600.0f

    data class Result(
        val accepted: Boolean,
        val frameSpan: Int,
        val amplitudeRatio: Float,
        val referenceOrResidualSamples: FloatArray
    )

    /**
     * [startFrame] and [endFrame] are inclusive, matching the native loop.
     * Invalid native span lengths (outside 9..144) return a negative result
     * with zero ratio and no sample buffer. Invalid array bounds are rejected
     * at the Kotlin boundary rather than reading outside the source vector.
     */
    fun classify(
        source: FloatArray,
        startFrame: Int,
        endFrame: Int
    ): Result {
        require(startFrame >= 0) { "Start frame must be non-negative." }
        require(endFrame >= startFrame) { "End frame must not precede start frame." }
        require(endFrame < source.size) { "End frame is outside the source vector." }

        val span = endFrame - startFrame
        if (span !in MINIMUM_FRAME_SPAN..MAXIMUM_FRAME_SPAN) {
            return Result(
                accepted = false,
                frameSpan = span,
                amplitudeRatio = 0.0f,
                referenceOrResidualSamples = FloatArray(0)
            )
        }

        val sampleCount = span + 1
        val reference = FloatArray(sampleCount)
        var sineAbsoluteSum = 0.0f
        var sourceAbsoluteSum = 0.0f

        for (index in 0..span) {
            val sineValue = sin(
                index.toDouble() * TWO_PI / span.toDouble()
            ).toFloat()
            reference[index] = sineValue
            sineAbsoluteSum += abs(sineValue)
            sourceAbsoluteSum += abs(source[startFrame + index])
        }

        val ratio = sourceAbsoluteSum / sineAbsoluteSum
        if (ratio > MAXIMUM_AMPLITUDE_RATIO ||
            ratio < MINIMUM_AMPLITUDE_RATIO
        ) {
            return Result(
                accepted = false,
                frameSpan = span,
                amplitudeRatio = ratio,
                referenceOrResidualSamples = reference
            )
        }

        var outlierCount = 0
        for (index in 1 until span) {
            val residual = source[startFrame + index] / ratio - reference[index]
            reference[index] = residual
            // Native code increments unless abs(residual) < 1.0f.
            // Keep the same comparison so NaN is counted as an outlier.
            if (!(abs(residual) < 1.0f)) {
                outlierCount++
            }
        }

        return Result(
            accepted = outlierCount.toFloat() <= span.toFloat() * 0.5f,
            frameSpan = span,
            amplitudeRatio = ratio,
            referenceOrResidualSamples = reference
        )
    }

    private const val TWO_PI = 6.283185307179586
}
