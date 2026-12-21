package com.kmj.vea.engine

/**
 * Negative-direction 1024-point complex core from FUN_18007D700.
 *
 * Native order for this size is:
 *   FUN_18007CB90 -> FUN_180081080 -> FUN_18007C1C0
 *
 * The C1C0 size selector reduces (N >> 2) by powers of four until it is <= 8.
 * For N=1024 the terminal selector is 4: the selector==8 special body is
 * skipped, but the general else body performs schedule-driven exchanges and
 * imaginary sign-bit toggles. Larger sizes have different branch geometry
 * and are deliberately rejected here.
 */
object S5MegpoidNativeFftReverseLargeComplexKernel :
    S5MegpoidNativeComplexDirectionKernel {

    override fun transformInPlace(
        work: FloatArray,
        fftSize: Int,
        direction: S5MegpoidNativeFftDirection,
        integerSchedule: IntArray,
        floatCoefficients: FloatArray
    ) {
        require(direction == S5MegpoidNativeFftDirection.NEGATIVE) {
            "This composition models only the negative-direction D700 path."
        }
        require(fftSize == 1024) {
            "The reverse large-size complex path is currently recovered for 1024 points only."
        }
        require(work.size >= fftSize) {
            "The reverse 1024-point complex workspace is shorter than 1024 Floats."
        }
        val geometry = S5MegpoidNativeFftPlanDescriptorLayout.forFftSize(fftSize)
        require(integerSchedule.size == geometry.scheduleElementCount) {
            "The reverse 1024-point integer schedule does not match the native plan geometry."
        }
        require(floatCoefficients.size == geometry.floatElementCount) {
            "The reverse 1024-point coefficient table does not match the native plan geometry."
        }
        require(integerSchedule[0] == fftSize / 4) {
            "The reverse 1024-point schedule[0] must equal N/4."
        }
        require(work.take(fftSize).all { it.isFinite() }) {
            "The reverse 1024-point complex workspace contains a non-finite value."
        }

        // FUN_18007CB90 uses the reverse-direction twiddle lanes and mirrored
        // phase signs; it is not interchangeable with the positive F170 stage.
        S5MegpoidNativeFftReverseDirectionPreStage.transformInPlace(
            fftSize = fftSize,
            work = work,
            coefficientTable = floatCoefficients
        )

        // FUN_18007D700 dispatches the same 1024-point outer stage scheduler.
        S5MegpoidNativeFft1024OuterStageExecutor.execute(
            work = work,
            coefficientTable = floatCoefficients,
            fftSize = fftSize
        )

        // FUN_18007C1C0 selector 4 enters its schedule-driven else branch.
        // This swaps complex pairs and toggles imaginary sign bits from the
        // native int schedule; it is not the selector==8 special branch.
        S5MegpoidNativeFftReverseDirectionPostStage1024.apply(
            fftSize = fftSize,
            work = work,
            integerSchedule = integerSchedule
        )

        require(work.take(fftSize).all { it.isFinite() }) {
            "The reverse 1024-point complex core produced a non-finite value."
        }
    }
}
