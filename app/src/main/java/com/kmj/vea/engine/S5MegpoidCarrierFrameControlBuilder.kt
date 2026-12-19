package com.kmj.vea.engine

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
 * Builds the active carrier controls in FUN_1800C7AD0.
 *
 * The matrix element count is descriptor(+0x20).count *
 * descriptor(+0x60).count. Production uses the same native S5 statistics
 * kernels as the global feature normalizer; tests can inject the scalar
 * reference backend. Epsilon is supplied explicitly because the source/value
 * of render-root word +0x15C has not yet been recovered.
 *
 * This builds only the scalar controls. It does not produce the upstream
 * render-context feature matrix or claim bit-exact parity for the complete
 * native statistics dispatch.
 */
object S5MegpoidCarrierFrameControlBuilder {
    fun build(
        featureMatrix: FloatArray,
        descriptorCountAt20: Int,
        descriptorCountAt60: Int,
        epsilonAtRoot15C: Float,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel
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

        val (mean, inverseStd) = statistics.computeMeanAndInverseStd(
            sum = statistics.reduceSumAndSquares(featureMatrix).first,
            sumSquares = statistics.reduceSumAndSquares(featureMatrix).second,
            count = expectedCount.toInt(),
            epsilon = epsilonAtRoot15C
        )
        require(mean.isFinite() && inverseStd.isFinite() && inverseStd > 0f) {
            "Carrier statistics produced an invalid mean or inverse standard deviation."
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
