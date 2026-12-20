package com.kmj.vea.engine

/**
 * Post-core positive-direction output permutation from FUN_18007B930.
 *
 * The callback receives the exact N-Float complex work region and the native
 * integer schedule. It must not allocate or normalize the spectrum.
 */
fun interface S5MegpoidNativeFftForwardPostStage {
    fun apply(
        fftSize: Int,
        work: FloatArray,
        integerSchedule: IntArray
    )
}

/**
 * Composes the known positive large-size complex-core path:
 *
 * FUN_18007F170 -> FUN_1800800C0 / FUN_180081080 -> FUN_18007B930.
 *
 * The final post-stage is injected because its schedule-driven complex
 * permutation is still being ported. This class does not claim a complete
 * production forward FFT until that callback is supplied by the native
 * FUN_18007B930 implementation and differentially verified.
 */
class S5MegpoidNativeFftForwardLargeComplexKernel(
    private val postStage: S5MegpoidNativeFftForwardPostStage
) : S5MegpoidNativeComplexDirectionKernel {

    override fun transformInPlace(
        work: FloatArray,
        fftSize: Int,
        direction: S5MegpoidNativeFftDirection,
        integerSchedule: IntArray,
        floatCoefficients: FloatArray
    ) {
        require(direction == S5MegpoidNativeFftDirection.POSITIVE) {
            "This composition models only the positive-direction FCA0 path."
        }
        require(fftSize == 1024) {
            "The supplied Megpoid large-size schedule is currently verified for 1024 points."
        }
        require(work.size >= fftSize) {
            "The positive large-size complex workspace is shorter than 1024 Floats."
        }
        require(integerSchedule.size >=
            S5MegpoidNativeFftPlanDescriptorLayout.forFftSize(fftSize).scheduleElementCount) {
            "The positive large-size FFT integer schedule is incomplete."
        }
        require(floatCoefficients.size >= 252) {
            "The positive large-size FFT coefficient table is incomplete."
        }
        require(integerSchedule[0] == fftSize / 4) {
            "The positive large-size FFT schedule[0] must equal N/4."
        }
        require(work.take(fftSize).all { it.isFinite() }) {
            "The positive large-size FFT workspace contains a non-finite value."
        }

        // FUN_18007FCA0 enters this direction-specific preparation before
        // invoking the size-selected staged complex core.
        S5MegpoidNativeFftForwardDirectionPreStage.transformInPlace(
            fftSize = fftSize,
            work = work,
            coefficientTable = floatCoefficients
        )

        // FUN_180081080 performs the four quarter passes; each quarter invokes
        // the full 20-call FUN_1800800C0 256-Float inner schedule.
        S5MegpoidNativeFft1024OuterStageExecutor.execute(
            work = work,
            coefficientTable = floatCoefficients,
            fftSize = fftSize
        )

        // FUN_18007B930 is intentionally required, not silently replaced by
        // identity or a guessed permutation.
        postStage.apply(
            fftSize = fftSize,
            work = work,
            integerSchedule = integerSchedule
        )

        require(work.take(fftSize).all { it.isFinite() }) {
            "The positive large-size complex core produced a non-finite work value."
        }
    }
}
