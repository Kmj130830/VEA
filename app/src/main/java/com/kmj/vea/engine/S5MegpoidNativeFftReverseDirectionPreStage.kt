package com.kmj.vea.engine

/**
 * Float32 port of the negative-direction radix-eight preparation
 * FUN_18007CB90.
 *
 * This is intentionally separate from FUN_18007F170: inverse direction uses
 * different signs and a different pair of mirrored-index equations. The
 * parent FUN_18007D700 calls this before the staged complex core for sizes
 * >= 32.
 *
 * [coefficientOffset] and all workspace indices are measured in Float values.
 */
object S5MegpoidNativeFftReverseDirectionPreStage {
    fun transformInPlace(
        fftSize: Int,
        work: FloatArray,
        coefficientTable: FloatArray,
        coefficientOffset: Int = 0
    ) {
        require(fftSize >= 32 && fftSize % 8 == 0) {
            "FUN_18007CB90 requires an FFT size >= 32 divisible by eight."
        }
        require(work.size >= fftSize) {
            "The reverse-direction FFT work buffer is shorter than fftSize."
        }
        require(coefficientOffset >= 0 &&
            coefficientOffset <= coefficientTable.size - 4) {
            "FUN_18007CB90 requires coefficient entries [1..3] at the requested offset."
        }
        require(work.take(fftSize).all { it.isFinite() }) {
            "The reverse-direction FFT work buffer contains a non-finite value."
        }

        val q = fftSize ushr 3
        val l2 = q * 2
        val l4 = q * 4
        val l6 = q * 6

        var f17 = -work[1] - work[l4 + 1]
        val f21 = work[l4 + 1] - work[1]
        val f19 = work[0] + work[l4]
        val f23 = work[0] - work[l4]
        val f15 = work[l2] - work[l6]
        val f10 = work[l2] + work[l6]
        val f8 = work[l2 + 1] + work[l6 + 1]
        val f12 = work[l2 + 1] - work[l6 + 1]

        work[1] = f17 - f8
        work[0] = f10 + f19
        work[l2] = f19 - f10
        work[l2 + 1] = f8 + f17
        work[l4 + 1] = f15 + f21
        work[l4] = f12 + f23
        work[l6] = f23 - f12
        work[l6 + 1] = f21 - f15

        val coefficientOne = coefficientTable[coefficientOffset + 1]
        val coefficientTwo = coefficientTable[coefficientOffset + 2]
        val coefficientThree = coefficientTable[coefficientOffset + 3]

        val loopCount = if (q > 4) ((q - 5) ushr 2) + 1 else 0
        if (loopCount > 0) {
            val maxCoefficientIndex = coefficientOffset + 7 + (loopCount - 1) * 4
            require(maxCoefficientIndex < coefficientTable.size) {
                "The reverse-direction FFT pre-stage coefficient lane is incomplete."
            }
        }

        var recurrenceOne = 0f
        var recurrenceTwo = 1f
        var recurrenceThree = 0f
        var recurrenceFour = 1f

        var rightBase = l2 + 4
        var leftBase = l2 - 4
        var coefficientBase = coefficientOffset + 2

        repeat(loopCount) {
            val c4 = coefficientTable[coefficientBase + 2]
            val c5 = coefficientTable[coefficientBase + 3]
            val c6 = coefficientTable[coefficientBase + 4]
            val c7 = coefficientTable[coefficientBase + 5]

            recurrenceTwo = (c4 + recurrenceTwo) * coefficientTwo
            val x23 = work[rightBase - 1 - l2] - work[rightBase + l2 - 1]
            val x22 = work[rightBase - 1 - l2] + work[rightBase + l2 - 1]
            recurrenceOne = (c5 + recurrenceOne) * coefficientTwo
            recurrenceFour = (c6 + recurrenceFour) * coefficientThree
            val x24 = work[rightBase + l2 - 2] + work[rightBase - 2 - l2]
            val x35 = work[rightBase - 2 - l2] - work[rightBase + l2 - 2]
            val x9 = work[rightBase + 1 - l2] - work[rightBase + l2 + 1]
            val x18 = work[rightBase + 1 - l2] + work[rightBase + l2 + 1]
            recurrenceThree = (c7 + recurrenceThree) * coefficientThree
            val x11 = work[rightBase + l2 * 2] + work[rightBase]
            val x20 = work[rightBase - l2] + work[rightBase + l2]
            val x33 = work[rightBase - l2] - work[rightBase + l2]
            val x28 = work[rightBase] - work[rightBase + l2 * 2]
            val x16 = work[rightBase - 2] + work[rightBase + l2 * 2 - 2]
            val x26 = work[rightBase - 2] - work[rightBase + l2 * 2 - 2]
            val x14 = work[rightBase + l2 * 2 - 1] + work[rightBase - 1]
            val x30 = work[rightBase - 1] - work[rightBase + l2 * 2 - 1]
            val x19 = work[rightBase + l2 * 2 + 1] + work[rightBase + 1]
            val x31 = work[rightBase + 1] - work[rightBase + l2 * 2 + 1]

            work[rightBase - 2 - l2] = x16 + x24
            work[rightBase - 1 - l2] = x22 - x14
            work[rightBase - l2] = x11 + x20
            work[rightBase + 1 - l2] = x18 - x19
            work[rightBase - 2] = x24 - x16
            work[rightBase - 1] = x14 + x22
            val d14 = x30 + x35
            work[rightBase + 1] = x19 + x18
            val d16 = x26 + x23
            val d34 = x34Placeholder(x35, x30)
            work[rightBase] = x20 - x11
            val d23 = x23 - x26
            val d33 = x33 + x32Placeholder(x33, x31)
            val d9 = x9 - x28
            val d11 = x28 + x9
            work[rightBase + l2 - 2] = recurrenceOne * d16 - recurrenceTwo * d14
            val d15 = x33 - x31
            val d31 = x31 + x33
            work[rightBase + l2 - 1] = recurrenceOne * d14 + recurrenceTwo * d16
            work[rightBase + l2] = c5 * d9 - c4 * d33
            work[rightBase + l2 + 1] = c5 * d33 + c4 * d9
            work[rightBase + l2 * 2 - 2] = recurrenceThree * d23 + recurrenceFour * d34
            work[rightBase + l2 * 2 - 1] = recurrenceFour * d23 - recurrenceThree * d34
            work[rightBase + l2 * 2] = c7 * d11 + c6 * d31
            work[rightBase + l2 * 2 + 1] = c6 * d11 - c7 * d31

            val left26 = work[leftBase + l2 * 2 + 2] + work[leftBase + 2]
            val left19 = work[leftBase + 2] - work[leftBase + l2 * 2 + 2]
            val left24 = -work[leftBase + 3] - work[leftBase + l2 * 2 + 3]
            val left35 = work[leftBase + l2 * 2 + 3] - work[leftBase + 3]
            val left18 = work[leftBase + l2 + 2] + work[leftBase + l2 * 3 + 2]
            val left32 = work[leftBase + l2 + 2] - work[leftBase + l2 * 3 + 2]
            val left16 = work[leftBase + l2 + 3] + work[leftBase + l2 * 3 + 3]
            val left28 = work[leftBase + l2 + 3] - work[leftBase + l2 * 3 + 3]
            val left11 = work[leftBase + l2] + work[leftBase + l2 * 3]
            val left33 = work[leftBase + l2] - work[leftBase + l2 * 3]
            val left20 = -work[leftBase + 1] - work[leftBase + l2 * 2 + 1]
            val left34 = work[leftBase + l2 * 2 + 1] - work[leftBase + 1]
            val left23 = work[leftBase] - work[leftBase + l2 * 2]
            val left22 = work[leftBase] + work[leftBase + l2 * 2]
            val left9 = work[leftBase + l2 + 1] + work[leftBase + l2 * 3 + 1]
            val left30 = work[leftBase + l2 + 1] - work[leftBase + l2 * 3 + 1]

            work[leftBase + 3] = left24 - left16
            work[leftBase + 2] = left18 + left26
            val left14 = left28 + left19
            work[leftBase] = left11 + left22
            work[leftBase + 1] = left20 - left9
            work[leftBase + l2 + 3] = left16 + left24
            work[leftBase + l2 + 1] = left9 + left20
            val left9b = left32 + left35
            work[leftBase + l2] = left22 - left11
            val left11b = left33 + left34
            work[leftBase + l2 + 2] = left26 - left18
            work[leftBase + l2 * 2 + 2] = recurrenceOne * left14 - recurrenceTwo * left9b
            work[leftBase + l2 * 2 + 3] = recurrenceOne * left9b + recurrenceTwo * left14
            val left15 = left23 - left30
            work[leftBase + l2 * 2] = c5 * left15 - c4 * left11b
            val left23b = left23 - left30
            val left19b = left19 - left28
            work[leftBase + l2 * 2 + 1] = c5 * left11b + c4 * left15
            val left35b = left30 + left23
            val left33b = left33 + left34
            work[leftBase + l2 * 3 + 2] = recurrenceThree * left19b + recurrenceFour * left33b
            work[leftBase + l2 * 3 + 3] = recurrenceFour * left19b - recurrenceThree * left33b
            work[leftBase + l2 * 3] = c6 * left35b + c7 * left23b
            work[leftBase + l2 * 3 + 1] = c7 * left35b - c6 * left23b

            rightBase += 4
            leftBase -= 4
            coefficientBase += 4
            recurrenceOne = c5
            recurrenceTwo = c4
            recurrenceThree = c7
            recurrenceFour = c6
        }

        val f11 = (recurrenceOne + coefficientOne) * coefficientTwo
        val f10 = (recurrenceTwo + coefficientOne) * coefficientTwo
        val f14 = (recurrenceFour - coefficientOne) * coefficientThree
        val f12 = (recurrenceThree - coefficientOne) * coefficientThree
        val l5 = q * 5
        val l7 = q * 7
        val l3 = q * 3

        val a15 = -work[q - 1] - work[l5 - 1]
        val a23 = work[l5 - 1] - work[q - 1]
        val a19 = work[l5 - 2] + work[q - 2]
        val a9 = work[q - 2] - work[l5 - 2]
        val a25 = work[l3 - 2] + work[l7 - 2]
        val a21 = work[l3 - 2] - work[l7 - 2]
        val a27 = work[l3 - 1] + work[l7 - 1]
        val a17 = work[l3 - 1] - work[l7 - 1]
        val a31 = a21 + a23
        work[q - 2] = a25 + a19
        val a29 = a17 + a9
        val a9b = a9 - a17
        work[q - 1] = a15 - a27
        val a23b = a23 - a21
        work[l3 - 1] = a27 + a15
        work[l3 - 2] = a19 - a25
        work[l5 - 2] = f10 * a29 - f11 * a31
        work[l5 - 1] = f10 * a31 + f11 * a29
        work[l7 - 2] = f12 * a23b + f14 * a9b
        work[l7 - 1] = f14 * a23b - f12 * a9b

        val b15 = work[l5] + work[q]
        val b21 = work[q] - work[l5]
        val b25 = work[l3] + work[l7]
        val b17 = work[l3] - work[l7]
        val b27 = work[l3 + 1] + work[l7 + 1]
        val b31 = work[l3 + 1] - work[l7 + 1]
        val b29 = -work[q + 1] - work[l5 + 1]
        val b19 = work[l5 + 1] - work[q + 1]
        work[q] = b25 + b15
        work[q + 1] = b29 - b27
        work[l3 + 1] = b27 + b29
        val b27b = b31 + b21
        work[l3] = b15 - b25
        val b21b = b21 - b31
        val b25b = b17 + b19
        val b19b = b19 - b17
        work[l5] = (b27b - b25b) * coefficientOne
        work[l5 + 1] = (b25b + b27b) * coefficientOne
        work[l7] = (b19b + b21b) * -coefficientOne
        work[l7 + 1] = (b19b - b21b) * -coefficientOne

        val c27 = work[l3 + 2] + work[l7 + 2]
        val c31 = -work[q + 3] - work[l5 + 3]
        val c17 = work[l3 + 2] - work[l7 + 2]
        val c19 = work[l5 + 3] - work[q + 3]
        val c8 = work[l3 + 3] + work[l7 + 3]
        val c29 = work[l3 + 3] - work[l7 + 3]
        val c15 = work[l5 + 2] + work[q + 2]
        val c21 = work[q + 2] - work[l5 + 2]
        val c25 = c29 + c21
        work[q + 3] = c31 - c8
        work[q + 2] = c27 + c15
        work[l3 + 3] = c8 + c31
        val c8b = c17 + c19
        work[l3 + 2] = c15 - c27
        val c19b = c19 - c17
        val c21b = c21 - c29
        work[l5 + 2] = f11 * c25 - f10 * c8b
        work[l5 + 3] = f11 * c8b + f10 * c25
        work[l7 + 3] = f12 * c19b - f14 * c21b
        work[l7 + 2] = f14 * c19b + f12 * c21b

        require(work.take(fftSize).all { it.isFinite() }) {
            "The reverse-direction FFT pre-stage produced a non-finite value."
        }
    }

    private fun x34Placeholder(valueA: Float, valueB: Float): Float = valueA + valueB
    private fun x32Placeholder(valueA: Float, valueB: Float): Float = valueA + valueB
}
