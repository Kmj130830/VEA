package com.kmj.vea.engine

/**
 * Float32 port of the positive-direction input preparation FUN_18007F170.
 *
 * FUN_18007FCA0 calls this before dispatching the positive complex core when
 * N >= 0x21. It is not the same kernel as FUN_1800803F0: this helper receives
 * the complex work area and the direction-specific base coefficient lane.
 *
 * Work and coefficient offsets are measured in Float elements.
 */
object S5MegpoidNativeFftForwardDirectionPreStage {
    fun transformInPlace(
        fftSize: Int,
        work: FloatArray,
        coefficientTable: FloatArray,
        coefficientOffset: Int = 0
    ) {
        require(fftSize >= 32 && fftSize % 8 == 0) {
            "FUN_18007F170 requires an FFT size >= 32 divisible by eight."
        }
        require(work.size >= fftSize) {
            "The positive-direction FFT work buffer is shorter than fftSize."
        }
        require(coefficientOffset >= 0 &&
            coefficientOffset <= coefficientTable.size - 4) {
            "FUN_18007F170 requires coefficient entries [1..3] at the requested offset."
        }
        require(work.take(fftSize).all { it.isFinite() }) {
            "The positive-direction FFT work buffer contains a non-finite value."
        }

        val q = fftSize ushr 3
        val l2 = q * 2
        val l4 = q * 4
        val l6 = q * 6

        val firstReal = work[0] + work[l4]
        val firstImag = work[1] + work[l4 + 1]
        val differenceReal = work[0] - work[l4]
        val differenceImag = work[1] - work[l4 + 1]
        val middleRealDifference = work[l2] - work[l6]
        val middleRealSum = work[l2] + work[l6]
        val middleImagSum = work[l2 + 1] + work[l6 + 1]
        val middleImagDifference = work[l2 + 1] - work[l6 + 1]

        work[0] = middleRealSum + firstReal
        work[1] = middleImagSum + firstImag
        work[l2] = firstReal - middleRealSum
        work[l2 + 1] = firstImag - middleImagSum
        work[l4 + 1] = middleRealDifference + differenceImag
        work[l4] = differenceReal - middleImagDifference
        work[l6 + 1] = differenceImag - middleRealDifference
        work[l6] = middleImagDifference + differenceReal

        val coefficientOne = coefficientTable[coefficientOffset + 1]
        val coefficientTwo = coefficientTable[coefficientOffset + 2]
        val coefficientThree = coefficientTable[coefficientOffset + 3]
        var recurrenceOne = 1f
        var recurrenceTwo = 0f
        var recurrenceThree = 1f
        var recurrenceFour = 0f

        val loopCount = if (q > 4) ((q - 5) ushr 2) + 1 else 0
        if (loopCount > 0) {
            val maximumCoefficientIndex = coefficientOffset + 7 + (loopCount - 1) * 4
            require(maximumCoefficientIndex < coefficientTable.size) {
                "The positive-direction FFT pre-stage coefficient lane is incomplete."
            }

            var rightBase = l2 + 4
            var leftBase = l2 - 4
            var coefficientBase = coefficientOffset + 2

            repeat(loopCount) {
                val c4 = coefficientTable[coefficientBase + 2]
                val c5 = coefficientTable[coefficientBase + 3]
                val c6 = coefficientTable[coefficientBase + 4]
                val c7 = coefficientTable[coefficientBase + 5]

                recurrenceOne = (c4 + recurrenceOne) * coefficientTwo
                val x23 = work[rightBase - 1 - l2] - work[rightBase + l2 - 1]
                val x22 = work[rightBase - 1 - l2] + work[rightBase + l2 - 1]
                recurrenceTwo = (c5 + recurrenceTwo) * coefficientTwo
                recurrenceThree = (c6 + recurrenceThree) * coefficientThree
                val x24 = work[rightBase + l2 - 2] + work[rightBase - 2 - l2]
                val x35 = work[rightBase - 2 - l2] - work[rightBase + l2 - 2]
                val x9 = work[rightBase + 1 - l2] - work[rightBase + l2 + 1]
                val x18 = work[rightBase + 1 - l2] + work[rightBase + l2 + 1]
                recurrenceFour = (c7 + recurrenceFour) * coefficientThree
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
                work[rightBase - 1 - l2] = x14 + x22
                work[rightBase - l2] = x11 + x20
                work[rightBase + 1 - l2] = x19 + x18
                work[rightBase - 2] = x24 - x16
                work[rightBase - 1] = x22 - x14
                work[rightBase] = x20 - x11

                val d14 = x35 - x30
                val d30 = x30 + x35
                work[rightBase + 1] = x18 - x19
                val d19 = x26 + x23
                val d23 = x23 - x26
                val d11 = x28 + x9
                val d9 = x9 - x28
                work[rightBase + l2 - 2] = recurrenceOne * d14 - recurrenceTwo * d19
                val d16 = x33 - x31
                val d31 = x31 + x33
                work[rightBase + l2 - 1] = recurrenceOne * d19 + recurrenceTwo * d14
                work[rightBase + l2] = c4 * d16 - c5 * d11
                work[rightBase + l2 + 1] = c4 * d11 + c5 * d16
                work[rightBase + l2 * 2 - 2] = recurrenceFour * d23 + recurrenceThree * d30
                work[rightBase + l2 * 2 - 1] = recurrenceThree * d23 - recurrenceFour * d30
                work[rightBase + l2 * 2] = c7 * d9 + c6 * d31
                work[rightBase + l2 * 2 + 1] = c6 * d9 - c7 * d31

                val left26 = work[leftBase + l2 * 2 + 3] + work[leftBase + 3]
                val left19 = work[leftBase + 3] - work[leftBase + l2 * 2 + 3]
                val left28 = work[leftBase + l2 * 2 + 2] + work[leftBase + 2]
                val left36 = work[leftBase + 2] - work[leftBase + l2 * 2 + 2]
                val left24 = work[leftBase + l2 * 2] + work[leftBase]
                val left34 = work[leftBase] - work[leftBase + l2 * 2]
                val left22 = work[leftBase + l2 * 2 + 1] + work[leftBase + 1]
                val left23 = work[leftBase + 1] - work[leftBase + l2 * 2 + 1]
                val left18 = work[leftBase + l2 + 3] + work[leftBase + l2 * 3 + 3]
                val left20 = work[leftBase + l2 + 2] + work[leftBase + l2 * 3 + 2]
                val left33 = work[leftBase + l2 + 3] - work[leftBase + l2 * 3 + 3]
                val left30 = work[leftBase + l2 + 2] - work[leftBase + l2 * 3 + 2]
                val left14 = work[leftBase + l2] + work[leftBase + l2 * 3]
                val left31 = work[leftBase + l2] - work[leftBase + l2 * 3]
                val left9 = work[leftBase + l2 + 1] + work[leftBase + l2 * 3 + 1]
                val left35 = work[leftBase + l2 + 1] - work[leftBase + l2 * 3 + 1]

                work[leftBase + 3] = left18 + left26
                work[leftBase + 2] = left20 + left28
                val left16 = left36 - left33
                work[leftBase + 1] = left9 + left22
                val left11 = left30 + left19
                val left33b = left33 + left36
                work[leftBase] = left14 + left24
                work[leftBase + l2 + 1] = left22 - left9
                work[leftBase + l2] = left24 - left14
                work[leftBase + l2 + 2] = left28 - left20
                work[leftBase + l2 + 3] = left26 - left18
                work[leftBase + l2 * 2 + 2] =
                    recurrenceTwo * left16 - recurrenceOne * left11
                val left9b = left31 + left23
                work[leftBase + l2 * 2 + 3] =
                    recurrenceTwo * left11 + recurrenceOne * left16
                val left15 = left34 - left35
                work[leftBase + l2 * 2] = c5 * left15 - c4 * left9b
                work[leftBase + l2 * 2 + 1] = c5 * left9b + c4 * left15
                val left19b = left19 - left30
                val left35b = left35 + left34
                val left23b = left23 - left31
                work[leftBase + l2 * 3 + 2] =
                    recurrenceThree * left19b + recurrenceFour * left33b
                work[leftBase + l2 * 3 + 3] =
                    recurrenceFour * left19b - recurrenceThree * left33b
                work[leftBase + l2 * 3] = c6 * left23b + c7 * left35b
                work[leftBase + l2 * 3 + 1] = c7 * left23b - c6 * left35b

                rightBase += 4
                leftBase -= 4
                coefficientBase += 4
                recurrenceOne = c4
                recurrenceTwo = c5
                recurrenceThree = c6
                recurrenceFour = c7
            }
        }

        val f9 = (recurrenceTwo + coefficientOne) * coefficientTwo
        val f10 = (recurrenceOne + coefficientOne) * coefficientTwo
        val f11 = (recurrenceFour - coefficientOne) * coefficientThree
        val f12 = (recurrenceThree - coefficientOne) * coefficientThree
        val l5 = q * 5
        val l7 = q * 7
        val l3 = q * 3

        val a29 = work[l5 - 1] + work[q - 1]
        val a23 = work[q - 1] - work[l5 - 1]
        val a27 = work[l3 - 1] + work[l7 - 1]
        val a19 = work[l3 - 1] - work[l7 - 1]
        val a15 = work[l5 - 2] + work[q - 2]
        val a25 = work[l3 - 2] + work[l7 - 2]
        val a17 = work[l3 - 2] - work[l7 - 2]
        val a21 = work[q - 2] - work[l5 - 2]

        work[q - 1] = a27 + a29
        val a32 = a17 + a23
        val a23b = a23 - a17
        work[l3 - 1] = a29 - a27
        work[l3 - 2] = a15 - a25
        val a27b = a21 - a19
        val a19b = a19 + a21
        work[l5 - 2] = f10 * a27b - f9 * a32
        work[l5 - 1] = f10 * a32 + f9 * a27b
        work[l7 - 2] = f12 * a23b + f11 * a19b
        work[l7 - 1] = f11 * a23b - f12 * a19b

        val b15 = work[l5] + work[q]
        val b29 = work[l5 + 1] + work[q + 1]
        val b23 = work[q + 1] - work[l5 + 1]
        val b21 = work[q] - work[l5]
        val b27 = work[l3 + 1] + work[l7 + 1]
        val b32 = work[l3] + work[l7]
        val b17 = work[l3] - work[l7]
        val b19 = work[l3 + 1] - work[l7 + 1]
        val b25 = b17 + b23
        work[q + 1] = b27 + b29
        val b23b = b23 - b17
        work[q] = b32 + b15
        work[l3 + 1] = b29 - b27
        val b27b = b21 - b19
        val b19b = b19 + b21
        work[l3] = b15 - b32
        work[l5] = (b27b - b25) * coefficientOne
        work[l5 + 1] = (b25 + b27b) * coefficientOne
        work[l7] = (b23b + b19b) * -coefficientOne
        work[l7 + 1] = (b23b - b19b) * -coefficientOne

        val c25 = work[l3 + 2] + work[l7 + 2]
        val c15 = work[l5 + 2] + work[q + 2]
        val c21 = work[q + 2] - work[l5 + 2]
        val c17 = work[l3 + 2] - work[l7 + 2]
        val c29 = work[l5 + 3] + work[q + 3]
        val c8 = work[l3 + 3] + work[l7 + 3]
        val c19 = work[l3 + 3] - work[l7 + 3]
        val c23 = work[q + 3] - work[l5 + 3]
        work[q + 2] = c25 + c15
        val c32 = c21 - c19
        val c27 = c17 + c23
        work[q + 3] = c8 + c29
        work[l3 + 2] = c15 - c25
        work[l3 + 3] = c29 - c8
        work[l5 + 2] = f9 * c32 - f10 * c27
        val c19b = c19 + c21
        val c23b = c23 - c17
        work[l5 + 3] = f9 * c27 + f10 * c32
        work[l7 + 3] = f12 * c23b - f11 * c19b
        work[l7 + 2] = f11 * c23b + f12 * c19b

        require(work.take(fftSize).all { it.isFinite() }) {
            "The positive-direction FFT pre-stage produced a non-finite value."
        }
    }
}
