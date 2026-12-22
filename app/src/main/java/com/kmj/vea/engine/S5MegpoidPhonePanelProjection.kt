package com.kmj.vea.engine

/**
 * Geometry of the model-selected phone-panel projection in FUN_1800c7ad0.
 *
 * Native FUN_180131220 computes panelWidth * positions independent output
 * rows from a padded activation workspace. Each half-float weight row and
 * activation workspace has roundUp(inputFeatures, 8) elements. The kernel
 * consumes that padded tail; callers must preserve the actual workspace
 * values instead of silently assuming that they are zero.
 */
data class S5MegpoidPhonePanelProjectionShape(
    val panelWidth: Int,
    val positions: Int,
    val inputFeatures: Int
) {
    val outputCount: Int
        get() = checkedProduct(panelWidth, positions)

    val paddedInputFeatures: Int
        get() = ((inputFeatures.toLong() + 7L) / 8L * 8L).also {
            require(it <= Int.MAX_VALUE.toLong()) {
                "Padded phone-panel input width exceeds the supported integer range."
            }
        }.toInt()

    init {
        require(panelWidth > 0 && positions > 0 && inputFeatures > 0)
        checkedProduct(panelWidth, positions)
        require(paddedInputFeatures > 0)
    }

    private fun checkedProduct(left: Int, right: Int): Int {
        val value = left.toLong() * right.toLong()
        require(value > 0L && value <= Int.MAX_VALUE.toLong()) {
            "Phone-panel projection geometry exceeds the supported FloatArray size."
        }
        return value.toInt()
    }
}

/**
 * Detached snapshot of the native float16 projection matrix.
 *
 * Storage is output-major: [panelOutput][roundUp(inputFeatures, 8)].
 * Each element is an IEEE-754 binary16 bit pattern. The source loader /
 * float32-to-half packing routine FUN_180131320 remains a separate boundary.
 */
class S5MegpoidPhonePanelHalfProjectionWeights(
    val shape: S5MegpoidPhonePanelProjectionShape,
    halfBits: ShortArray
) {
    private val values = halfBits.copyOf()

    init {
        val expected = shape.outputCount.toLong() * shape.paddedInputFeatures.toLong()
        require(expected <= Int.MAX_VALUE.toLong() && values.size.toLong() == expected) {
            "Half projection weights must contain outputCount * paddedInputFeatures values."
        }
    }

    fun copyHalfBits(): ShortArray = values.copyOf()

    internal fun halfAt(outputIndex: Int, inputIndex: Int): Short {
        require(outputIndex in 0 until shape.outputCount)
        require(inputIndex in 0 until shape.paddedInputFeatures)
        return values[outputIndex * shape.paddedInputFeatures + inputIndex]
    }
}

/**
 * Portable reference for the half-float phone-panel projection.
 *
 * It reproduces the recovered tensor geometry and scalar mathematical
 * operation over the full padded workspace:
 *   panel[o] = sum_k(float16(weights[o,k]) * activationWorkspace[k])
 * followed by the optional +0x120 additive lane and optional tanhf.
 *
 * Native FUN_180131220 uses F16C/AVX vector accumulation and a particular
 * horizontal reduction order. This scalar implementation is a comparison
 * oracle, not a bit-exact replacement for the native SIMD kernel.
 */
object S5MegpoidPhonePanelProjectionReference {
    fun project(
        weights: S5MegpoidPhonePanelHalfProjectionWeights,
        activationWorkspace: FloatArray,
        additiveLaneEnabled: Boolean = false,
        additiveLane: FloatArray? = null,
        tanhEnabled: Boolean = false
    ): FloatArray {
        val shape = weights.shape
        require(activationWorkspace.size == shape.paddedInputFeatures) {
            "Phone-panel activation workspace must contain roundUp(inputFeatures, 8) values."
        }
        require(activationWorkspace.all { it.isFinite() }) {
            "Phone-panel activation workspace contains a non-finite input value."
        }
        if (additiveLaneEnabled && additiveLane != null) {
            require(additiveLane.size == shape.outputCount) {
                "Optional additive lane must contain panelWidth * positions values."
            }
        }

        val output = FloatArray(shape.outputCount)
        for (out in 0 until shape.outputCount) {
            var sum = 0.0f
            for (input in 0 until shape.paddedInputFeatures) {
                val weight = binary16ToFloat(weights.halfAt(out, input))
                sum += weight * activationWorkspace[input]
            }
            if (additiveLaneEnabled && additiveLane != null) {
                sum += additiveLane[out]
            }
            output[out] = if (tanhEnabled) {
                kotlin.math.tanh(sum.toDouble()).toFloat()
            } else {
                sum
            }
        }
        return output
    }

    /** Decodes one raw IEEE-754 binary16 bit pattern without platform APIs. */
    fun binary16ToFloat(bits: Short): Float {
        val half = bits.toInt() and 0xffff
        val sign = (half and 0x8000) shl 16
        val exponent = (half ushr 10) and 0x1f
        val fraction = half and 0x03ff

        val floatBits = when (exponent) {
            0 -> {
                if (fraction == 0) {
                    sign
                } else {
                    var normalized = fraction
                    var unbiasedExponent = -14
                    while ((normalized and 0x0400) == 0) {
                        normalized = normalized shl 1
                        unbiasedExponent--
                    }
                    normalized = normalized and 0x03ff
                    sign or
                        ((unbiasedExponent + 127) shl 23) or
                        (normalized shl 13)
                }
            }
            0x1f -> sign or 0x7f800000 or (fraction shl 13)
            else -> sign or
                ((exponent - 15 + 127) shl 23) or
                (fraction shl 13)
        }
        return Float.fromBits(floatBits)
    }
}
