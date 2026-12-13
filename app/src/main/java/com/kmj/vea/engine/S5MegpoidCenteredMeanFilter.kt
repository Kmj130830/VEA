package com.kmj.vea.engine

/**
 * Ports the float-vector filtering behavior recovered from FUN_1801451B0.
 *
 * Empty input stays empty. For fewer than five samples, the native helper
 * fills the output with the arithmetic mean of the complete input. For
 * five or more samples, it applies a centered five-sample moving average;
 * the first/last two frames use only the in-range neighbors.
 *
 * This is a generic event-boundary preprocessing helper, not the final
 * frame pitch track and not an F0/Gaussian distribution operation.
 */
internal object S5MegpoidCenteredMeanFilter {
    fun apply(source: FloatArray): FloatArray {
        val size = source.size
        if (size == 0) return FloatArray(0)

        if (size < WINDOW_SIZE) {
            var sum = 0.0f
            for (sample in source) {
                sum += sample
            }
            val mean = sum / size.toFloat()
            return FloatArray(size) { mean }
        }

        val output = FloatArray(size)
        var rollingSum = 0.0f

        for (frameIndex in source.indices) {
            if (frameIndex < PRIME_EDGE_FRAMES || frameIndex + EDGE_WIDTH >= size) {
                val start = maxOf(0, frameIndex - EDGE_WIDTH)
                val endExclusive = minOf(size, frameIndex + EDGE_WIDTH + 1)
                var sum = 0.0f
                var count = 0
                for (index in start until endExclusive) {
                    sum += source[index]
                    count++
                }
                rollingSum = sum
                output[frameIndex] = sum / count.toFloat()
            } else {
                // FUN_1801451B0 maintains the centered five-frame sum by
                // removing the element leaving the window and adding the
                // new element entering it. Keep this float32 operation order.
                rollingSum = (rollingSum - source[frameIndex - EDGE_WIDTH - 1]) +
                    source[frameIndex + EDGE_WIDTH]
                output[frameIndex] = rollingSum / WINDOW_SIZE.toFloat()
            }
        }

        return output
    }

    private const val WINDOW_SIZE = 5
    private const val EDGE_WIDTH = WINDOW_SIZE / 2
    private const val PRIME_EDGE_FRAMES = EDGE_WIDTH + 1
}
