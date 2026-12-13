package com.kmj.vea.engine

/**
 * Float32 scalar interpolation recovered from VSM's FUN_180099010.
 *
 * For finite same-strict-sign endpoints, it uses a fused multiply-add and
 * applies the native direction-sensitive one-sided bound. Opposite-sign or
 * zero endpoints use the direct linear expression. Non-finite inputs follow
 * the native fallback branches rather than being rejected.
 *
 * This is a generic scalar helper; it is not named as a pitch, vibrato, or
 * UI parameter operation.
 */
internal object S5MegpoidScalarSectionInterpolator {
    fun interpolate(start: Float, end: Float, fraction: Float): Float {
        if (start.isFinite() && end.isFinite() && fraction.isFinite()) {
            val sameStrictSign =
                ((0.0f < start) || (end < 0.0f)) &&
                ((start < 0.0f) || (0.0f < end))

            if (sameStrictSign) {
                if (fraction != 1.0f) {
                    val fused = fusedMultiplyAddFloat(
                        fraction,
                        end - start,
                        start
                    )
                    val useUpperBound = (1.0f < fraction) != (start < end)
                    if (useUpperBound) {
                        return if (fused <= end) fused else end
                    }
                    return if (end <= fused) fused else end
                }
                return end
            }

            return (1.0f - fraction) * start + end * fraction
        }

        // The native helper distinguishes NaN from infinity by testing the
        // absolute IEEE-754 bit pattern against the infinity threshold.
        val endpointsAreNotNaN = !start.isNaN() && !end.isNaN()
        if (endpointsAreNotNaN) {
            if (!fraction.isNaN()) {
                if (fraction.isInfinite()) {
                    return (end - start) * fraction
                }
                if (fraction < 0.0f) {
                    return start - end
                }
                if (1.0f < fraction) {
                    return end - start
                }
                return (1.0f - fraction) * start + end * fraction
            }
            // Native fallback assigns param_1 = param_3, then adds param_3.
            return fraction + fraction
        }

        // If either endpoint is NaN, native fallback sums both endpoints,
        // then adds the interpolation fraction.
        return (start + end) + fraction
    }

    /**
     * The target function calls fmaf(param3, param2 - param1, param1).
     * A double-precision FMA followed by one float conversion preserves the
     * single-rounding result for ordinary Float operands on the Android/JVM
     * runtime while avoiding a non-fused multiply-plus-add.
     */
    private fun fusedMultiplyAddFloat(
        multiplicand: Float,
        multiplier: Float,
        addend: Float
    ): Float = Math.fma(
        multiplicand.toDouble(),
        multiplier.toDouble(),
        addend.toDouble()
    ).toFloat()
}
