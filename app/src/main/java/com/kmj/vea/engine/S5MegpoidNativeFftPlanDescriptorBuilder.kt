package com.kmj.vea.engine

/**
 * Assembles the in-memory payload values for one FUN_18004EC80 plan entry.
 *
 * The returned arrays are ordinary Kotlin arrays: this does not reproduce
 * native aligned allocation, descriptor pointer ownership, or FFT execution.
 */
object S5MegpoidNativeFftPlanDescriptorBuilder {
    fun build(fftSize: Int): S5MegpoidNativeFftPlanDescriptorPayload {
        require(fftSize > 0) {
            "Native FFT plan descriptor requires a positive FFT size."
        }

        val geometry = S5MegpoidNativeFftPlanDescriptorLayout.forFftSize(fftSize)
        val integerSchedule =
            S5MegpoidNativeFftStageScheduleBuilder.buildIntegerSchedule(fftSize)

        // FUN_18004EC80 marks the coefficient prefix as prepared after the
        // suffix-extension path has been entered.
        if (integerSchedule[1].toLong() * 4L < fftSize.toLong()) {
            integerSchedule[1] = fftSize ushr 2
        }

        val floatCoefficients =
            S5MegpoidNativeFftCoefficientTableBuilder.build(fftSize)

        return S5MegpoidNativeFftPlanDescriptorPayload(
            fftSize = fftSize,
            geometry = geometry,
            integerSchedule = integerSchedule,
            floatCoefficients = floatCoefficients
        )
    }
}

data class S5MegpoidNativeFftPlanDescriptorPayload(
    val fftSize: Int,
    val geometry: S5MegpoidNativeFftPlanDescriptorGeometry,
    val integerSchedule: IntArray,
    val floatCoefficients: FloatArray
)
