package com.kmj.vea.engine

/** Direction selected by FUN_180082A30 before dispatching the complex core. */
enum class S5MegpoidNativeFftDirection {
    NEGATIVE,
    POSITIVE
}

/**
 * Small direct butterflies from FUN_18007D700 (negative) and
 * FUN_18007FCA0 (positive).
 *
 * The native small branch operates on the first fftSize Float values of its
 * interleaved complex-work array. The surrounding real-spectrum split and
 * recombination in FUN_180082A30 are intentionally not included here.
 */
object S5MegpoidNativeFftSmallButterfly {
    fun transformInPlace(
        work: FloatArray,
        fftSize: Int,
        direction: S5MegpoidNativeFftDirection
    ) {
        require(fftSize == 4 || fftSize == 8) {
            "Only the native direct 4- and 8-size butterfly paths are ported."
        }
        require(work.size >= fftSize) {
            "FFT work buffer is shorter than the requested small transform."
        }

        if (fftSize == 4) {
            val x0 = work[0]
            val x1 = work[1]
            val x2 = work[2]
            val x3 = work[3]

            work[0] = x2 + x0
            work[1] = x3 + x1
            work[2] = x0 - x2
            work[3] = x1 - x3
            return
        }

        when (direction) {
            S5MegpoidNativeFftDirection.NEGATIVE -> transformEightNegative(work)
            S5MegpoidNativeFftDirection.POSITIVE -> transformEightPositive(work)
        }
    }

    private fun transformEightNegative(work: FloatArray) {
        val f13 = work[2] + work[6]
        val f12 = work[3] + work[7]
        val f16 = work[1] + work[5]
        val f18 = work[1] - work[5]
        val f14 = work[3] - work[7]
        val f15 = work[2] - work[6]
        val f17 = work[0] + work[4]
        val f19 = work[0] - work[4]

        work[1] = f12 + f16
        work[5] = f16 - f12
        work[0] = f13 + f17
        work[4] = f17 - f13
        work[3] = f18 - f15
        work[7] = f15 + f18
        work[2] = f14 + f19
        work[6] = f19 - f14
    }

    private fun transformEightPositive(work: FloatArray) {
        val f8 = work[2] + work[6]
        val f7 = work[3] + work[7]
        val f12 = work[0] + work[4]
        val f14 = work[0] - work[4]
        val f10 = work[2] - work[6]
        val f9 = work[3] - work[7]
        val f11 = work[1] + work[5]
        val f13 = work[1] - work[5]

        work[0] = f8 + f12
        work[4] = f12 - f8
        work[1] = f7 + f11
        work[5] = f11 - f7
        work[2] = f14 - f9
        work[6] = f9 + f14
        work[3] = f10 + f13
        work[7] = f13 - f10
    }
}
