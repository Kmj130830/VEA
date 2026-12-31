package com.kmj.vea.engine

/**
 * Direction-specific complex core called by native FUN_180082A30.
 *
 * The native function operates on N interleaved Float32 values (N/2 complex
 * values). Its direction-specific D700/FCA0 wrappers are deliberately injected:
 * they include the large-size preparation and output-order stages, which are
 * separate from this real-spectrum split/recombine wrapper.
 */
fun interface S5MegpoidNativeComplexDirectionKernel {
    fun transformInPlace(
        work: FloatArray,
        fftSize: Int,
        direction: S5MegpoidNativeFftDirection,
        integerSchedule: IntArray,
        floatCoefficients: FloatArray
    )
}

/**
 * Ports the real/complex boundary around FUN_180082A30.
 *
 * Negative direction performs the real-spectrum preconditioning before its
 * complex core. Positive direction runs its complex core first, applies the
 * paired-bin recombination, then joins DC/Nyquist.
 *
 * [work] is an N-Float scratch array containing N/2 interleaved complex
 * values. The integer schedule's first two entries and the coefficient
 * table's forward/reverse twiddle lanes are consumed exactly as the native
 * helper does. This class does not implement D700/FCA0 or their pre/post
 * permutations; those are supplied through [complexKernel].
 */
object S5MegpoidNativeRealSpectrumSplitJoin {
    fun transformInPlace(
        work: FloatArray,
        fftSize: Int,
        direction: S5MegpoidNativeFftDirection,
        integerSchedule: IntArray,
        floatCoefficients: FloatArray,
        complexKernel: S5MegpoidNativeComplexDirectionKernel
    ) {
        require(fftSize >= 4 && fftSize % 2 == 0) {
            "The native real-spectrum wrapper requires an even FFT size of at least four."
        }
        require(work.size >= fftSize) {
            "The native real-spectrum work buffer is shorter than fftSize."
        }
        require(work.take(fftSize).all { it.isFinite() }) {
            "The native real-spectrum work buffer contains a non-finite value."
        }

        val halfSize = fftSize ushr 1
        val loopCount = ((halfSize - 1) / 2).coerceAtLeast(0)
        val coefficientStart: Int
        val coefficientSpan: Int
        val coefficientStep: Int

        if (loopCount > 0) {
            require(integerSchedule.size >= 2) {
                "The native real-spectrum split requires two prepared integer schedule entries."
            }
            val first = integerSchedule[0]
            val second = integerSchedule[1]
            require(first >= 0 && second > 0) {
                "The native real-spectrum schedule entries must be non-negative with a positive reverse span."
            }
            val numerator = second.toLong() * 2L
            require(numerator <= Int.MAX_VALUE.toLong()) {
                "The native real-spectrum coefficient stride overflows Int."
            }
            val step = (numerator / halfSize.toLong()).toInt()
            require(step > 0) {
                "The native real-spectrum coefficient stride resolved to zero."
            }
            val lastForward = first.toLong() + step.toLong() * loopCount.toLong()
            val reverseStart = first.toLong() + second.toLong()
            val firstReverse = reverseStart - step.toLong()
            val lastReverse = reverseStart - step.toLong() * loopCount.toLong()
            require(firstReverse >= 0L && lastReverse >= 0L &&
                lastForward < floatCoefficients.size.toLong()) {
                "The native real-spectrum twiddle lanes exceed the prepared coefficient table."
            }
            coefficientStart = first
            coefficientSpan = second
            coefficientStep = step
        } else {
            coefficientStart = 0
            coefficientSpan = 0
            coefficientStep = 0
        }

        when (direction) {
            S5MegpoidNativeFftDirection.NEGATIVE -> {
                // Native inverse-direction real preconditioning.
                val first = work[0]
                val second = work[1]
                val halfDifference = (first - second) * 0.5f
                work[1] = halfDifference
                work[0] = first - halfDifference

                if (loopCount > 0) {
                    var lane = 2
                    var forwardIndex = coefficientStart
                    var reverseIndex = coefficientStart + coefficientSpan
                    repeat(loopCount) {
                        forwardIndex += coefficientStep
                        reverseIndex -= coefficientStep

                        val mirrorRealIndex = fftSize - lane
                        val mirrorImagIndex = fftSize + 1 - lane
                        val phaseRealDifference = work[lane] - work[mirrorRealIndex]
                        val phaseImagSum = work[lane + 1] + work[mirrorImagIndex]
                        val forwardCoefficient = floatCoefficients[forwardIndex]
                        val reverseCoefficient = 0.5f - floatCoefficients[reverseIndex]

                        val realCorrection =
                            phaseImagSum * forwardCoefficient +
                                phaseRealDifference * reverseCoefficient
                        val imagCorrection =
                            phaseImagSum * reverseCoefficient -
                                phaseRealDifference * forwardCoefficient

                        work[lane] -= realCorrection
                        work[lane + 1] -= imagCorrection
                        work[mirrorRealIndex] += realCorrection
                        work[mirrorImagIndex] -= imagCorrection
                        lane += 2
                    }
                }

                complexKernel.transformInPlace(
                    work = work,
                    fftSize = fftSize,
                    direction = direction,
                    integerSchedule = integerSchedule,
                    floatCoefficients = floatCoefficients
                )
            }

            S5MegpoidNativeFftDirection.POSITIVE -> {
                complexKernel.transformInPlace(
                    work = work,
                    fftSize = fftSize,
                    direction = direction,
                    integerSchedule = integerSchedule,
                    floatCoefficients = floatCoefficients
                )

                if (loopCount > 0) {
                    var lane = 2
                    var forwardIndex = coefficientStart
                    var reverseIndex = coefficientStart + coefficientSpan
                    repeat(loopCount) {
                        forwardIndex += coefficientStep
                        reverseIndex -= coefficientStep

                        val mirrorRealIndex = fftSize - lane
                        val mirrorImagIndex = fftSize + 1 - lane
                        val phaseRealDifference = work[lane] - work[mirrorRealIndex]
                        val phaseImagSum = work[lane + 1] + work[mirrorImagIndex]
                        val forwardCoefficient = floatCoefficients[forwardIndex]
                        val reverseCoefficient = 0.5f - floatCoefficients[reverseIndex]

                        val realCorrection =
                            phaseRealDifference * reverseCoefficient -
                                phaseImagSum * forwardCoefficient
                        val imagCorrection =
                            phaseRealDifference * forwardCoefficient +
                                phaseImagSum * reverseCoefficient

                        work[lane] -= realCorrection
                        work[lane + 1] -= imagCorrection
                        work[mirrorRealIndex] += realCorrection
                        work[mirrorImagIndex] -= imagCorrection
                        lane += 2
                    }
                }

                // Native positive-direction DC/Nyquist join.
                val dc = work[0]
                work[0] = work[1] + dc
                work[1] = dc - work[1]
            }
        }

        require(work.take(fftSize).all { it.isFinite() }) {
            "The native real-spectrum split/recombine stage produced a non-finite value."
        }
    }
}
