package com.kmj.vea.engine

/**
 * Direct stage-order port of FUN_18007DB00.
 *
 * This differs from S5MegpoidNativeFftSixteenFloatButterfly: the staged
 * FUN_1800800C0 caller consumes this kernel's direct output order and does
 * not route it through the final complex-transform direction permutation.
 */
object S5MegpoidNativeFftSixteenFloatStageKernel {
    fun transformInPlace(
        work: FloatArray,
        coefficientTable: FloatArray,
        coefficientOffset: Int = 0
    ) {
        require(work.size >= 16) {
            "The native 16-Float stage requires at least 16 work values."
        }
        require(coefficientOffset >= 0 &&
            coefficientOffset <= coefficientTable.size - 2) {
            "The native 16-Float stage requires coefficient entry [1]."
        }

        val x = work.copyOfRange(0, 16)
        val twiddle = coefficientTable[coefficientOffset + 1]

        val f3 = x[4] + x[12]
        val f4 = x[4] - x[12]
        val f8 = x[1] - x[9]
        val f10 = x[1] + x[9]
        val f6 = x[0] - x[8]
        val f12 = x[0] + x[8]
        val f1 = f3 + f12
        val f12Reduced = f12 - f3

        val f3Pair = x[5] + x[13]
        val f14 = x[3] - x[11]
        val f19Initial = x[5] - x[13]
        val f17 = x[3] + x[11]
        val f2 = f3Pair + f10
        val f10Reduced = f10 - f3Pair
        val f16 = f4 + f8
        val f8Reduced = f8 - f4
        val f15 = f6 - f19Initial

        val f4Pair = x[6] + x[14]
        val f5 = x[6] - x[14]
        val f19 = f19Initial + f6
        val f11 = x[2] - x[10]
        val f18 = x[2] + x[10]
        val f6Pair = x[7] + x[15]
        val f9 = x[7] - x[15]

        val f13 = f4Pair + f18
        val f7 = f5 + f14
        val f18Reduced = f18 - f4Pair
        val f4Reduced = f11 - f9
        val f9Reduced = f9 + f11
        val f14Reduced = f14 - f5
        val f11Reduced = f6Pair + f17
        val f17Reduced = f17 - f6Pair

        val f6Twiddled = (f4Reduced - f7) * twiddle
        val f5Twiddled = (f7 + f4Reduced) * twiddle
        val f4Twiddled = (f9Reduced - f14Reduced) * twiddle
        val f3Twiddled = (f14Reduced + f9Reduced) * twiddle

        work[8] = f6Twiddled + f15
        work[10] = f15 - f6Twiddled
        work[9] = f5Twiddled + f16
        work[12] = f19 - f3Twiddled
        work[11] = f16 - f5Twiddled
        work[14] = f3Twiddled + f19
        work[15] = f8Reduced - f4Twiddled
        work[13] = f4Twiddled + f8Reduced
        work[0] = f13 + f1
        work[2] = f1 - f13
        work[1] = f11Reduced + f2
        work[3] = f2 - f11Reduced
        work[5] = f18Reduced + f10Reduced
        work[7] = f10Reduced - f18Reduced
        work[4] = f12Reduced - f17Reduced
        work[6] = f17Reduced + f12Reduced
    }
}
