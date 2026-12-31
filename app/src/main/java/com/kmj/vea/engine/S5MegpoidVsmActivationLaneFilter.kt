package com.kmj.vea.engine

import kotlin.math.cos

/**
 * Scalar reference for S5API FUN_1800789f0.
 *
 * Each row has [7 header floats][K source-lane floats][K destination-lane
 * floats]. The helper creates 31 normalized coefficients using the native
 * one-sided cosine taper:
 *
 *   weight[t] = 0.54 - 0.46 * cos(pi * t / 30)
 *
 * It clears the destination lane B at row offset 7+K and fills it from
 * lane A at row offset 7:
 *
 *   laneB[row, feature] =
 *       sum(tapWeight[t] * laneA[clamp(row - 15 + t), feature])
 *
 * The two lanes do not alias. Header bytes and lane A are preserved.
 * This is a scalar comparison reference, not a bit-exact x86 SIMD port.
 */
object S5MegpoidVsmActivationLaneFilterReference {
    const val HEADER_FLOATS = 7
    const val TAP_COUNT = 31
    const val CENTER_TAP = 15

    fun fillSecondLaneFromFirstInPlace(
        backingRows: FloatArray,
        frameCount: Int,
        rowStride: Int,
        laneWidth: Int
    ) {
        require(frameCount >= 0) { "VSM activation frame count cannot be negative." }
        require(laneWidth > 0) { "VSM activation lane width must be positive." }
        require(rowStride.toLong() >= HEADER_FLOATS.toLong() + laneWidth.toLong() * 2L) {
            "VSM activation row stride must contain the header and both K-wide lanes."
        }

        val required = frameCount.toLong() * rowStride.toLong()
        require(required <= Int.MAX_VALUE.toLong() &&
            backingRows.size.toLong() >= required) {
            "VSM activation backing buffer is shorter than frameCount * rowStride."
        }
        if (frameCount == 0) return

        val weights = normalizedNativeCosineWindowWeights()
        for (frame in 0 until frameCount) {
            val sourceOffset = frame * rowStride + HEADER_FLOATS
            val destinationOffset = sourceOffset + laneWidth

            // FUN_1800789f0 clears lane B before accumulating its taps.
            backingRows.fill(
                0f,
                destinationOffset,
                destinationOffset + laneWidth
            )

            for (tap in 0 until TAP_COUNT) {
                val sourceFrame = (frame - CENTER_TAP + tap)
                    .coerceIn(0, frameCount - 1)
                val tapSourceOffset = sourceFrame * rowStride + HEADER_FLOATS
                val weight = weights[tap]
                for (feature in 0 until laneWidth) {
                    val target = destinationOffset + feature
                    backingRows[target] += backingRows[tapSourceOffset + feature] * weight
                }
            }
        }
    }

    fun normalizedNativeCosineWindowWeights(): FloatArray {
        val weights = FloatArray(TAP_COUNT)
        var sum = 0f
        for (tap in 0 until TAP_COUNT) {
            val angle = (tap.toFloat() * 3.1415927f) / 30.0f
            val value = 0.54f - 0.46f * cos(angle)
            weights[tap] = value
            sum += value
        }
        require(sum.isFinite() && sum > 0f) {
            "Native VSM cosine-window normalization sum is invalid."
        }
        for (tap in weights.indices) weights[tap] /= sum
        return weights
    }
}
