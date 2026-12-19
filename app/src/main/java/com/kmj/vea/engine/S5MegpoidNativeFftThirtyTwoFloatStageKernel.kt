package com.kmj.vea.engine

/**
 * Ports the in-place 32-Float stage kernel FUN_18007E820.
 *
 * The first argument is a 32-Float work segment. The second argument is the
 * coefficient block pointer passed by the parent FFT stage; coefficientOffset
 * is measured in Float elements, not bytes. The kernel reads block entries
 * [1], [4], [5], [6], [7], [8], and [9].
 *
 * This is distinct from FUN_18007E140 and from the direction-specific
 * 32-Float permutation helper. Parent-stage coefficient selection remains
 * the caller's responsibility.
 */
object S5MegpoidNativeFftThirtyTwoFloatStageKernel {
    /**
     * FUN_18007FFF0 / FUN_1800800C0 pass the coefficient block at
     * param_5 + (param_4 - 0x20) * sizeof(Float). The FFT plan builder stores
     * its quarter-size in the first integer schedule slot (param_4).
     */
    fun coefficientOffsetForQuarterSize(quarterSize: Int): Int {
        require(quarterSize >= 32 && (quarterSize and (quarterSize - 1)) == 0) {
            "The native 32-Float stage requires a power-of-two quarter-size of at least 32."
        }
        return quarterSize - 32
    }

    fun transformForQuarterSize(
        work: FloatArray,
        coefficientTable: FloatArray,
        quarterSize: Int
    ) {
        transformInPlace(
            work = work,
            coefficientTable = coefficientTable,
            coefficientOffset = coefficientOffsetForQuarterSize(quarterSize)
        )
    }

    fun transformInPlace(
        work: FloatArray,
        coefficientTable: FloatArray,
        coefficientOffset: Int = 0
    ) {
        require(work.size >= 32) {
            "The native 32-Float stage requires at least 32 work values."
        }
        require(coefficientOffset >= 0 && coefficientOffset <= coefficientTable.size - 10) {
            "Coefficient block must contain entries [1] through [9] at the requested offset."
        }

        // Snapshot only the active segment: the native code computes from its
        // original inputs before replacing the 32 output values.
        val x = work.copyOfRange(0, 32)

        var f31 = coefficientTable[coefficientOffset + 1]
        var f7 = x[9] + x[24]
        var f1 = x[8] - x[25]
        var f18 = x[25] + x[8]
        var f22 = x[0] - x[17]
        var f14 = x[9] - x[24]
        var f19 = x[17] + x[0]
        var f6 = coefficientTable[coefficientOffset + 4]
        var f2 = coefficientTable[coefficientOffset + 5]
        var f37 = -coefficientTable[coefficientOffset + 7]
        var f3 = coefficientTable[coefficientOffset + 8]
        var f30 = coefficientTable[coefficientOffset + 9]

        var f4 = (f1 - f7) * f31
        f7 = (f7 + f1) * f31
        var f26 = x[1] + x[16]
        f1 = f4 + f22
        var f17 = x[1] - x[16]
        f22 = f22 - f4
        f4 = f7 + f26
        f26 = f26 - f7
        var f11 = x[2] - x[19]
        f7 = (f18 - f14) * f31
        var f15 = (f14 + f18) * f31
        var f8 = f7 + f17
        var f5 = f19 - f15
        f17 = f17 - f7
        f15 = f15 + f19
        f7 = x[3] + x[18]
        var f9 = f11 * f6 - f7 * f2
        var f27 = x[19] + x[2]
        var f23 = x[3] - x[18]
        f14 = x[10] - x[27]
        var f20 = x[27] + x[10]
        f11 = f11 * f2 + f7 * f6
        f7 = x[11] + x[26]
        f18 = f7 * f37 + f14 * coefficientTable[coefficientOffset + 6]
        f14 = f14 * f37 - f7 * coefficientTable[coefficientOffset + 6]
        f7 = f14 + f9
        f9 = f9 - f14
        f14 = f18 + f11
        f11 = f11 - f18
        f19 = x[11] - x[26]
        var f28 = f27 * f37 + f23 * coefficientTable[coefficientOffset + 6]
        f18 = f27 * coefficientTable[coefficientOffset + 6] - f23 * f37
        var f10 = f19 * f2 + f20 * f6
        var f12 = f19 * f6 - f20 * f2
        f2 = f18 - f10
        f10 = f10 + f18
        f18 = f28 - f12
        f12 = f12 + f28
        f20 = x[4] - x[21]
        f6 = x[5] + x[20]
        f19 = f20 * f30 + f6 * f3
        var f34 = f20 * f3 - f6 * f30
        var f29 = x[5] - x[20]
        var f24 = x[21] + x[4]
        f23 = x[13] + x[28]
        var f21 = x[13] - x[28]
        f6 = coefficientTable[coefficientOffset + 6]
        f20 = x[12] - x[29]
        f27 = f23 * f30 + f20 * f3
        f20 = f20 * f30 - f23 * f3
        var f35 = 0f
        var f25 = 0f
        var f38 = f27 + f19
        f19 = f19 - f27
        var f36 = f20 + f34
        f34 = f34 - f20
        f20 = x[29] + x[12]
        f23 = f24 * f30 - f29 * f3
        f28 = f20 * f3 - f21 * f30
        var f13 = f20 * f30 + f21 * f3
        f20 = f23 - f28
        f28 = f28 + f23
        f23 = x[7] + x[22]
        f30 = f29 * f30 + f24 * f3
        f3 = f30 - f13
        f13 = f13 + f30
        f27 = x[6] - x[23]
        f21 = x[15] + x[30]
        f30 = f27 * f37 + f23 * f6
        f35 = f27 * f6 - f23 * f37
        f27 = x[14] - x[31]
        f25 = x[15] - x[30]
        f24 = x[31] + x[14]
        f29 = x[23] + x[6]
        var f16 = f38 + f4
        f23 = f27 * coefficientTable[coefficientOffset + 5] -
            f21 * coefficientTable[coefficientOffset + 4]
        f21 = f21 * coefficientTable[coefficientOffset + 5] +
            f27 * coefficientTable[coefficientOffset + 4]
        f27 = x[7] - x[22]
        var f32 = f23 + f35
        var f33 = f21 + f30
        f30 = f30 - f21
        f35 = f35 - f23
        f23 = f29 * coefficientTable[coefficientOffset + 5] +
            f27 * coefficientTable[coefficientOffset + 4]
        f21 = f27 * coefficientTable[coefficientOffset + 5] -
            f29 * coefficientTable[coefficientOffset + 4]
        f29 = f36 + f1
        f27 = f24 * f37 - f25 * f6
        f6 = f25 * f37 + f24 * f6
        f24 = f33 + f14
        f14 = f14 - f33
        f33 = f27 + f23
        f25 = f6 + f21
        f21 = f21 - f6
        f23 = f23 - f27
        f4 = f4 - f38
        f6 = f32 + f7
        f7 = f7 - f32

        work[1] = f24 + f16
        work[3] = f16 - f24
        f1 = f1 - f36
        work[0] = f6 + f29
        work[2] = f29 - f6
        work[5] = f7 + f4
        work[4] = f1 - f14
        work[6] = f14 + f1

        f6 = f9 - f30
        f30 = f30 + f9
        work[7] = f4 - f7
        f7 = f22 - f19
        f19 = f19 + f22
        f4 = f35 + f11
        f11 = f11 - f35
        f14 = f34 + f26
        f1 = (f6 - f4) * f31
        f4 = (f4 + f6) * f31
        work[8] = f1 + f7
        f26 = f26 - f34
        f6 = (f30 - f11) * f31
        work[9] = f4 + f14
        f11 = (f11 + f30) * f31
        work[10] = f7 - f1
        work[11] = f14 - f4
        f1 = f20 + f5
        f30 = f2 - f33
        work[13] = f6 + f26
        work[12] = f19 - f11
        f5 = f5 - f20
        work[15] = f26 - f6
        f33 = f33 + f2
        work[14] = f11 + f19
        f6 = f18 - f25
        f2 = f3 + f8
        f25 = f25 + f18
        f8 = f8 - f3
        work[16] = f30 + f1
        work[18] = f1 - f30
        work[17] = f6 + f2
        work[19] = f2 - f6
        f3 = f12 - f23
        work[20] = f5 - f25
        f23 = f23 + f12
        work[22] = f25 + f5
        f6 = f21 + f10
        f10 = f10 - f21
        work[21] = f33 + f8
        work[23] = f8 - f33
        f1 = f28 + f17
        f30 = f15 - f13
        f13 = f13 + f15
        f17 = f17 - f28
        f2 = (f6 - f3) * f31
        f3 = (f3 + f6) * f31
        work[24] = f2 + f30
        work[26] = f30 - f2
        work[25] = f3 + f1
        f6 = (f10 - f23) * f31
        f31 = (f23 + f10) * f31
        work[27] = f1 - f3
        work[29] = f6 + f17
        work[28] = f13 - f31
        work[30] = f31 + f13
        work[31] = f17 - f6
    }
}
