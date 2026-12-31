package com.kmj.vea.engine

/**
 * Direction-kernel selector for the native real FFT adapters.
 *
 * Small sizes use the recovered direction-specific leaves. The supplied
 * Megpoid 1024-point size uses the positive pre-stage, four-quarter staged
 * executor and recovered 1024 final complex-pair reorder. Other sizes remain
 * rejected until their size-specific outer and post-stage plans are ported.
 */
object S5MegpoidNativeFftComplexDirectionKernelSelector :
    S5MegpoidNativeComplexDirectionKernel {

    override fun transformInPlace(
        work: FloatArray,
        fftSize: Int,
        direction: S5MegpoidNativeFftDirection,
        integerSchedule: IntArray,
        floatCoefficients: FloatArray
    ) {
        when (fftSize) {
            4, 8, 16, 32 -> {
                S5MegpoidNativeFftSmallComplexDirectionKernel.transformInPlace(
                    work = work,
                    fftSize = fftSize,
                    direction = direction,
                    integerSchedule = integerSchedule,
                    floatCoefficients = floatCoefficients
                )
            }
            1024 -> {
                when (direction) {
                    S5MegpoidNativeFftDirection.POSITIVE -> {
                        S5MegpoidNativeFftForwardLargeComplexKernel(
                            postStage = S5MegpoidNativeFftForwardDirectionPostStage1024
                        ).transformInPlace(
                            work = work,
                            fftSize = fftSize,
                            direction = direction,
                            integerSchedule = integerSchedule,
                            floatCoefficients = floatCoefficients
                        )
                    }
                    S5MegpoidNativeFftDirection.NEGATIVE -> {
                        S5MegpoidNativeFftReverseLargeComplexKernel.transformInPlace(
                            work = work,
                            fftSize = fftSize,
                            direction = direction,
                            integerSchedule = integerSchedule,
                            floatCoefficients = floatCoefficients
                        )
                    }
                }
            }
            else -> throw IllegalArgumentException(
                "No fully composed native complex-direction kernel is registered for FFT size $fftSize."
            )
        }
    }
}
