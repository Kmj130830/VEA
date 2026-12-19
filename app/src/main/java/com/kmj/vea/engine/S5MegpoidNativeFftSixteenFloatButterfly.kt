package com.kmj.vea.engine

/**
 * Ports the 16-Float small/medium branch assembled by FUN_18007DB00 and the
 * direction-specific output reorder in FUN_18007D700 / FUN_18007FCA0.
 *
 * The native coefficient pointer is read at byte offset +0x04, i.e. element
 * [1] of the Float coefficient table.
 */
object S5MegpoidNativeFftSixteenFloatButterfly {
    fun transformInPlace(
        work: FloatArray,
        coefficientTable: FloatArray,
        direction: S5MegpoidNativeFftDirection
    ) {
        require(work.size >= 16) {
            "Native 16-Float FFT work buffer is shorter than 16 values."
        }
        require(coefficientTable.size >= 2) {
            "Native FFT coefficient table must contain entry [1]."
        }

        val twiddle = coefficientTable[1]

        val f3 = work[4] + work[12]
        val f4 = work[4] - work[12]
        val f8 = work[1] - work[9]
        val f10 = work[1] + work[9]
        val f6 = work[0] - work[8]
        val f12 = work[0] + work[8]
        val f1 = f3 + f12
        val f12Reduced = f12 - f3

        val f3Pair = work[5] + work[13]
        val f14 = work[3] - work[11]
        val f19Initial = work[5] - work[13]
        val f17 = work[3] + work[11]
        val f2 = f3Pair + f10
        val f10Reduced = f10 - f3Pair
        val f16 = f4 + f8
        val f8Reduced = f8 - f4
        val f15 = f6 - f19Initial

        val f4Pair = work[6] + work[14]
        val f5 = work[6] - work[14]
        val f19 = f19Initial + f6
        val f11 = work[2] - work[10]
        val f18 = work[2] + work[10]
        val f6Pair = work[7] + work[15]
        val f9 = work[7] - work[15]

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

        // Shared FUN_18007DB00 output before the direction-specific reorder.
        val core = FloatArray(16)
        core[8] = f6Twiddled + f15
        core[10] = f15 - f6Twiddled
        core[9] = f5Twiddled + f16
        core[12] = f19 - f3Twiddled
        core[11] = f16 - f5Twiddled
        core[14] = f3Twiddled + f19
        core[15] = f8Reduced - f4Twiddled
        core[13] = f4Twiddled + f8Reduced
        core[0] = f13 + f1
        core[2] = f1 - f13
        core[1] = f11Reduced + f2
        core[3] = f2 - f11Reduced
        core[5] = f18Reduced + f10Reduced
        core[7] = f10Reduced - f18Reduced
        core[4] = f12Reduced - f17Reduced
        core[6] = f17Reduced + f12Reduced

        val order = when (direction) {
            S5MegpoidNativeFftDirection.NEGATIVE ->
                intArrayOf(0, 1, 14, 15, 6, 7, 10, 11, 2, 3, 12, 13, 4, 5, 8, 9)
            S5MegpoidNativeFftDirection.POSITIVE ->
                intArrayOf(0, 1, 8, 9, 4, 5, 12, 13, 2, 3, 10, 11, 6, 7, 14, 15)
        }

        for (index in order.indices) {
            work[index] = core[order[index]]
        }
    }
}
