package com.kmj.vea.engine

import kotlin.math.cos

/**
 * Scalar reference for S5API FUN_1800789f0.
 *
 * The native helper creates a normalized 31-tap Hamming window and filters
 * the K-float lane beginning at offset +7 in each frame row. It writes back
 * into the same backing matrix, in ascending row order:
 *
 *   dst[row, feature] = sum(tapWeight[t] * src[clamp(row - 15 + t), feature])
 *
 * The native routine clears each destination row before reading its taps.
 * Because source and destination alias, earlier rows have already been
 * filtered when later rows consume them; the center row is also cleared
 * before its own source contribution is read. This order is intentional in
 * this reference and must not be replaced with an out-of-place convolution.
 *
 * Bytes after the first K-wide lane (including the second lane) are preserved.
 * The implementation is a scalar reference, not a bit-exact x86 SIMD port.
 */
object S5MegpoidVsmActivationLaneFilterReference {
    const val HEADER_FLOATS = 7
    const val TAP_COUNT = 31
    const val CENTER_TAP = 15

    fun filterFirstLaneInPlace(
        backingRows: FloatArray,
        frameCount: Int,
        rowStride: Int,
        laneWidth: Int
    ) {
        require(frameCount >= 0) { "VSM activation frame count cannot be negative." }
        require(laneWidth > 0) { "VSM activation lane width must be positive." }
        require(rowStride >= HEADER_FLOATS + laneWidth) {
            "VSM activation row stride must contain the header and first lane."
        }

        val required = frameCount.toLong() * rowStride.toLong()
        require(required <= Int.MAX_VALUE.toLong() &&
            backingRows.size.toLong() >= required) {
            "VSM activation backing buffer is shorter than frameCount * rowStride."
        }
        if (frameCount == 0) return

        val weights = normalizedHammingWeights()
        for (frame in 0 until frameCount) {
            val destinationOffset = frame * rowStride + HEADER_FLOATS
            backingRows.fill(
                0f,
                destinationOffset,
                destinationOffset + laneWidth
            )

            for (tap in 0 until TAP_COUNT) {
                val sourceFrame = (frame - CENTER_TAP + tap)
                    .coerceIn(0, frameCount - 1)
                val sourceOffset = sourceFrame * rowStride + HEADER_FLOATS
                val weight = weights[tap]
                for (feature in 0 until laneWidth) {
                    val target = destinationOffset + feature
                    backingRows[target] += backingRows[sourceOffset + feature] * weight
                }
            }
        }
    }

    fun normalizedHammingWeights(): FloatArray {
        val weights = FloatArray(TAP_COUNT)
        var sum = 0f
        for (tap in 0 until TAP_COUNT) {
            val angle = (tap.toFloat() * 3.1415927f) / 30.0f
            val value = 0.54f - 0.46f * cos(angle)
            weights[tap] = value
            sum += value
        }
        require(sum.isFinite() && sum > 0f) {
            "Native VSM Hamming-window normalization sum is invalid."
        }
        for (tap in weights.indices) weights[tap] /= sum
        return weights
    }
}
