package com.kmj.vea.engine

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Per-render-frame carrier affine controls recovered from the current
 * render-state feature matrix.
 *
 * Native render-root words +0x16A/+0x16B are signed int32 values. The active
 * carrier adapter consumes +0x16B as [scale] and +0x16A as [amplitude].
 */
data class S5MegpoidCarrierFrameControls(
    val meanWordInt32: Int,
    val inverseStdWordInt32: Int,
    val elementCount: Int
) {
    /** Native root word +0x16A promoted to float for the carrier affine. */
    val amplitude: Float
        get() = meanWordInt32.toFloat()

    /** Native root word +0x16B promoted to float for the carrier affine. */
    val scale: Float
        get() = inverseStdWordInt32.toFloat()
}

/**
 * Scalar reference for the statistics pass that populates the active carrier
 * controls in FUN_1800C7AD0.
 *
 * The matrix element count is descriptor(+0x20).count *
 * descriptor(+0x60).count. Epsilon is deliberately supplied by the caller:
 * the provenance/value of render-root word +0x15C has not yet been recovered.
 *
 * This helper does not claim bit-exact parity with the vendor's reduction
 * order or provide the missing upstream feature matrix.
 */
object S5MegpoidCarrierFrameControlBuilder {
    fun build(
        featureMatrix: FloatArray,
        descriptorCountAt20: Int,
        descriptorCountAt60: Int,
        epsilonAtRoot15C: Float
    ): S5MegpoidCarrierFrameControls {
        require(descriptorCountAt20 > 0 && descriptorCountAt60 > 0) {
            "Native carrier statistics dimensions must be positive."
        }
        val expectedCount = descriptorCountAt20.toLong() * descriptorCountAt60.toLong()
        require(expectedCount <= Int.MAX_VALUE.toLong()) {
            "Native carrier statistics matrix exceeds the supported FloatArray size."
        }
        require(featureMatrix.size.toLong() == expectedCount) {
            "Carrier statistics matrix must contain exactly $expectedCount values."
        }
        require(epsilonAtRoot15C.isFinite() && epsilonAtRoot15C >= 0f) {
            "Native carrier statistics epsilon must be finite and non-negative."
        }
        require(featureMatrix.all { it.isFinite() }) {
            "Carrier statistics matrix contains a non-finite value."
        }

        var sum = 0f
        var sumSquares = 0f
        for (value in featureMatrix) {
            sum += value
            sumSquares += value * value
        }
        require(sum.isFinite() && sumSquares.isFinite()) {
            "Carrier statistics accumulation overflowed float32."
        }

        val count = expectedCount.toFloat()
        val mean = sum / count
        val meanSquare = mean * mean
        val secondMoment = sumSquares / count
        val variance = max(secondMoment - meanSquare, 0f)
        val varianceWithEpsilon = variance + epsilonAtRoot15C
        require(mean.isFinite() && variance.isFinite() &&
            varianceWithEpsilon.isFinite() && varianceWithEpsilon > 0f) {
            "Carrier statistics produced an invalid mean or variance."
        }

        val inverseStd = 1f / sqrt(varianceWithEpsilon)
        require(inverseStd.isFinite()) {
            "Carrier inverse-standard-deviation value is not finite."
        }

        return S5MegpoidCarrierFrameControls(
            meanWordInt32 = truncateToInt32(mean, "mean"),
            inverseStdWordInt32 = truncateToInt32(inverseStd, "inverse standard deviation"),
            elementCount = expectedCount.toInt()
        )
    }

    /** Mirrors a finite float-to-signed-int32 truncation toward zero. */
    private fun truncateToInt32(value: Float, label: String): Int {
        val widened = value.toDouble()
        require(widened >= Int.MIN_VALUE.toDouble() &&
            widened < 2147483648.0) {
            "Carrier $label is outside the signed int32 conversion range."
        }
        return value.toInt()
    }
}
