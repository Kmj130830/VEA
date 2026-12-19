package com.kmj.vea.engine

/** Native leaf/stage routines observed inside FUN_1800800C0's 512-point branch. */
enum class S5MegpoidNativeFft512StageKernel {
    FUN_1800803F0,
    FUN_180080940,
    E140,
    E820
}

/**
 * One ordered native call. Workspace and coefficient offsets are measured
 * in Float elements, while nativeLengthArgument retains the original integer
 * argument supplied to FUN_1800803F0 / FUN_180080940.
 */
data class S5MegpoidNativeFft512StageCall(
    val kernel: S5MegpoidNativeFft512StageKernel,
    val workOffsetFloats: Int,
    val coefficientOffsetFloats: Int,
    val nativeLengthArgument: Int? = null
) {
    /** FUN_1800803F0 / FUN_180080940 operate over this full Float span. */
    val workspaceSpanFloats: Int
        get() = nativeLengthArgument ?: 32
}

/**
 * Reconstructed call order of the 512-point arm of FUN_1800800C0.
 *
 * This is a routing description, not yet a combined FFT executor. In
 * particular, FUN_1800803F0 and FUN_180080940 remain distinct from E140/E820.
 */
object S5MegpoidNativeFft512StageCallPlan {
    fun build(param2: Int): List<S5MegpoidNativeFft512StageCall> {
        val quarterSize = 512 / 4
        val e140CoefficientOffset = quarterSize - 8
        val e820CoefficientOffset = quarterSize - 0x20
        val forwardPrepassCoefficientOffset = quarterSize - 0x40
        val alternatePrepassCoefficientOffset = quarterSize - 0x80

        fun call(
            kernel: S5MegpoidNativeFft512StageKernel,
            workByteOffset: Int,
            coefficientOffset: Int,
            nativeLengthArgument: Int? = null
        ) = S5MegpoidNativeFft512StageCall(
            kernel = kernel,
            workOffsetFloats = workByteOffset / Float.SIZE_BYTES,
            coefficientOffsetFloats = coefficientOffset,
            nativeLengthArgument = nativeLengthArgument
        )

        val calls = mutableListOf(
            call(S5MegpoidNativeFft512StageKernel.FUN_1800803F0, 0x000, forwardPrepassCoefficientOffset, 0x80),
            call(S5MegpoidNativeFft512StageKernel.E140, 0x000, e140CoefficientOffset),
            call(S5MegpoidNativeFft512StageKernel.E820, 0x080, e820CoefficientOffset),
            call(S5MegpoidNativeFft512StageKernel.E140, 0x100, e140CoefficientOffset),
            call(S5MegpoidNativeFft512StageKernel.E140, 0x180, e140CoefficientOffset),
            call(
                S5MegpoidNativeFft512StageKernel.FUN_180080940,
                0x200,
                alternatePrepassCoefficientOffset,
                0x80
            ),
            call(S5MegpoidNativeFft512StageKernel.E140, 0x200, e140CoefficientOffset),
            call(S5MegpoidNativeFft512StageKernel.E820, 0x280, e820CoefficientOffset),
            call(S5MegpoidNativeFft512StageKernel.E140, 0x300, e140CoefficientOffset),
            call(S5MegpoidNativeFft512StageKernel.E820, 0x380, e820CoefficientOffset),
            call(S5MegpoidNativeFft512StageKernel.FUN_1800803F0, 0x400, forwardPrepassCoefficientOffset, 0x80),
            call(S5MegpoidNativeFft512StageKernel.E140, 0x400, e140CoefficientOffset),
            call(S5MegpoidNativeFft512StageKernel.E820, 0x480, e820CoefficientOffset),
            call(S5MegpoidNativeFft512StageKernel.E140, 0x500, e140CoefficientOffset),
            call(S5MegpoidNativeFft512StageKernel.E140, 0x580, e140CoefficientOffset)
        )

        if (param2 == 0) {
            calls += call(
                S5MegpoidNativeFft512StageKernel.FUN_180080940,
                0x600,
                alternatePrepassCoefficientOffset,
                0x80
            )
            calls += call(S5MegpoidNativeFft512StageKernel.E820, 0x780, e820CoefficientOffset)
        } else {
            calls += call(
                S5MegpoidNativeFft512StageKernel.FUN_1800803F0,
                0x600,
                forwardPrepassCoefficientOffset,
                0x80
            )
            calls += call(S5MegpoidNativeFft512StageKernel.E140, 0x780, e140CoefficientOffset)
        }

        calls += call(S5MegpoidNativeFft512StageKernel.E140, 0x600, e140CoefficientOffset)
        calls += call(S5MegpoidNativeFft512StageKernel.E820, 0x680, e820CoefficientOffset)
        calls += call(S5MegpoidNativeFft512StageKernel.E140, 0x700, e140CoefficientOffset)

        return calls
    }
}
