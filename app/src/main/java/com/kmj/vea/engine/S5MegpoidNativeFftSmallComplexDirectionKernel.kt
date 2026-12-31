package com.kmj.vea.engine

/**
 * Complete direction-specific complex core for native FFT sizes 4, 8, 16
 * and 32. These are the bounded small branches in FUN_18007D700 and
 * FUN_18007FCA0; larger sizes dispatch through the staged CB90/F170 paths
 * and are intentionally rejected here.
 */
object S5MegpoidNativeFftSmallComplexDirectionKernel :
    S5MegpoidNativeComplexDirectionKernel {

    override fun transformInPlace(
        work: FloatArray,
        fftSize: Int,
        direction: S5MegpoidNativeFftDirection,
        integerSchedule: IntArray,
        floatCoefficients: FloatArray
    ) {
        require(work.size >= fftSize) {
            "The small native complex core requires a workspace of fftSize Floats."
        }
        require(fftSize == 4 || fftSize == 8 || fftSize == 16 || fftSize == 32) {
            "The small native complex core supports only 4/8/16/32-point branches."
        }

        when (fftSize) {
            4, 8 -> S5MegpoidNativeFftSmallButterfly.transformInPlace(
                work = work,
                fftSize = fftSize,
                direction = direction
            )
            16 -> S5MegpoidNativeFftSixteenFloatButterfly.transformInPlace(
                work = work,
                coefficientTable = floatCoefficients,
                direction = direction
            )
            32 -> {
                require(integerSchedule.isNotEmpty() && integerSchedule[0] == 8) {
                    "The native 32-point branch requires schedule[0] == N/4 == 8."
                }
                S5MegpoidNativeFftThirtyTwoFloatButterfly.transformInPlace(
                    work = work,
                    coefficientTable = floatCoefficients,
                    direction = direction
                )
            }
        }
    }
}
