package com.kmj.vea.engine

/**
 * Exact Float32 port of the alternate 16-Float stage FUN_18007DDC0.
 *
 * Unlike FUN_18007DB00, this stage reads three independent coefficients at
 * table entries [1], [2] and [3] and writes its final stage ordering directly.
 * The parent 256-point stage supplies the coefficient block at
 * base + (quarterSize - 8) Float elements.
 */
object S5MegpoidNativeFftAlternateSixteenFloatButterfly {
    fun transformInPlace(
        work: FloatArray,
        coefficientTable: FloatArray,
        coefficientOffset: Int = 0
    ) {
        require(work.size >= 16) {
            "The alternate native 16-Float FFT stage requires at least 16 work values."
        }
        require(coefficientOffset >= 0 &&
            coefficientOffset <= coefficientTable.size - 4) {
            "The alternate native 16-Float FFT stage requires coefficient entries [1..3]."
        }

        val x = work.copyOfRange(0, 16)
        val coefficientOne = coefficientTable[coefficientOffset + 1]
        val coefficientTwo = coefficientTable[coefficientOffset + 2]
        val coefficientThree = coefficientTable[coefficientOffset + 3]

        var f1 = x[0] - x[9]
        var f5 = x[9] + x[0]
        var f9 = x[1] - x[8]
        var f4 = x[1] + x[8]
        var f10 = x[5] - x[12]
        var f20 = x[5] + x[12]
        var f2 = x[4] - x[13]
        var f6 = x[13] + x[4]

        var f19 = (f2 - f20) * coefficientOne
        var f3 = (f6 - f10) * coefficientOne
        var f11 = (f10 + f6) * coefficientOne
        var f21 = (f20 + f2) * coefficientOne

        f20 = x[2] - x[11]
        f6 = x[11] + x[2]
        f2 = x[3] + x[10]
        f10 = x[3] - x[10]
        var f15 = f20 * coefficientTwo - f2 * coefficientThree
        var f16 = f20 * coefficientThree + f2 * coefficientTwo
        f20 = f10 * coefficientThree + f6 * coefficientTwo
        f2 = x[6] - x[15]
        val f13Initial = x[7] + x[14]
        var f18 = f6 * coefficientThree - f10 * coefficientTwo
        f6 = x[7] - x[14]
        f10 = x[15] + x[6]
        var f12 = f2 * coefficientThree - f13Initial * coefficientTwo
        val f13 = f13Initial * coefficientThree + f2 * coefficientTwo

        f2 = f12 + f15
        val f14 = f10 * coefficientTwo - f6 * coefficientThree
        var f17 = f10 * coefficientThree + f6 * coefficientTwo
        f6 = f19 + f1
        f10 = f21 + f4
        f15 -= f12
        f16 -= f13
        f4 -= f21
        f1 -= f19

        work[0] = f2 + f6
        val f8 = f20 - f17
        work[1] = (f13 + f16) + f10
        f17 += f20
        work[2] = f6 - f2
        work[3] = f10 - (f13 + f16)

        val f21Combined = f18 - f14
        f2 = f3 + f9
        work[5] = f15 + f4
        work[4] = f1 - f16
        f9 -= f3
        work[6] = f16 + f1
        val f14Out = f14 + f18
        work[7] = f4 - f15

        val f7 = f5 - f11
        f11 += f5
        work[9] = f8 + f2
        work[11] = f2 - f8
        work[8] = f21Combined + f7
        work[10] = f7 - f21Combined
        work[12] = f11 - f17
        work[14] = f17 + f11
        work[15] = f9 - f14Out
        work[13] = f14Out + f9
    }
}
