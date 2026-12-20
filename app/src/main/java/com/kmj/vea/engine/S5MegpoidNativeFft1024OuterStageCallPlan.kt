package com.kmj.vea.engine

/**
 * Outer calls made by FUN_180081080 for the 1024-point complex FFT branch.
 *
 * This records only its ordered calls into FUN_1800803F0, FUN_180080940 and
 * FUN_1800800C0. Each FUN_1800800C0 call has its own 256-point inner schedule;
 * this descriptor does not claim to execute those kernels.
 */
enum class S5MegpoidNativeFft1024OuterKernel {
    FUN_1800803F0,
    FUN_180080940,
    FUN_1800800C0
}

data class S5MegpoidNativeFft1024OuterStageCall(
    val kernel: S5MegpoidNativeFft1024OuterKernel,
    val workOffsetFloats: Int,
    val coefficientOffsetFromBaseFloats: Int?,
    val nativeLengthArgument: Int?,
    val secondModeArgument: Int? = null
) {
    init {
        require(workOffsetFloats >= 0)
        require(nativeLengthArgument == null || nativeLengthArgument > 0)
        require(
            (kernel == S5MegpoidNativeFft1024OuterKernel.FUN_1800800C0) ==
                (secondModeArgument != null)
        )
        require(
            (kernel == S5MegpoidNativeFft1024OuterKernel.FUN_1800800C0) ==
                (nativeLengthArgument == null)
        )
        require(
            (kernel == S5MegpoidNativeFft1024OuterKernel.FUN_1800800C0) ==
                (coefficientOffsetFromBaseFloats == null)
        )
    }
}

/**
 * Reproduces the 1024-point outer recursion and three subsequent quarter-size
 * passes in FUN_180081080. Offsets are converted from native byte arithmetic
 * to Float elements; coefficient offsets remain relative to the supplied
 * twiddle/coefficient base pointer.
 */
object S5MegpoidNativeFft1024OuterStageCallPlan {
    fun build(fftSize: Int): List<S5MegpoidNativeFft1024OuterStageCall> {
        require(fftSize == 1024) {
            "This outer call plan is currently verified only for AI Megpoid's 1024-point FFT."
        }

        val quarterSize = fftSize / 4
        val halfQuarter = quarterSize / 2
        val firstCoefficientOffset = quarterSize - halfQuarter
        val inverseCoefficientOffset = quarterSize - quarterSize

        fun prepass(
            kernel: S5MegpoidNativeFft1024OuterKernel,
            workOffset: Int,
            coefficientOffset: Int
        ) = S5MegpoidNativeFft1024OuterStageCall(
            kernel = kernel,
            workOffsetFloats = workOffset,
            coefficientOffsetFromBaseFloats = coefficientOffset,
            nativeLengthArgument = quarterSize
        )

        fun stage(workOffset: Int, mode: Int) =
            S5MegpoidNativeFft1024OuterStageCall(
                kernel = S5MegpoidNativeFft1024OuterKernel.FUN_1800800C0,
                workOffsetFloats = workOffset,
                coefficientOffsetFromBaseFloats = null,
                nativeLengthArgument = null,
                secondModeArgument = mode
            )

        return listOf(
            prepass(
                S5MegpoidNativeFft1024OuterKernel.FUN_1800803F0,
                workOffset = fftSize - quarterSize,
                coefficientOffset = firstCoefficientOffset
            ),
            stage(workOffset = fftSize - quarterSize, mode = 1),
            prepass(
                S5MegpoidNativeFft1024OuterKernel.FUN_1800803F0,
                workOffset = fftSize - quarterSize * 2,
                coefficientOffset = firstCoefficientOffset
            ),
            stage(workOffset = fftSize - quarterSize * 2, mode = 1),
            prepass(
                S5MegpoidNativeFft1024OuterKernel.FUN_180080940,
                workOffset = fftSize - quarterSize * 3,
                coefficientOffset = inverseCoefficientOffset
            ),
            stage(workOffset = fftSize - quarterSize * 3, mode = 0),
            prepass(
                S5MegpoidNativeFft1024OuterKernel.FUN_1800803F0,
                workOffset = 0,
                coefficientOffset = firstCoefficientOffset
            ),
            stage(workOffset = 0, mode = 1)
        )
    }
}
