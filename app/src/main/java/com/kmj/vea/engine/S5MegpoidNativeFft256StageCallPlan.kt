package com.kmj.vea.engine

/** Native leaf and prepass kernels called by the 256-point FUN_1800800C0 arm. */
enum class S5MegpoidNativeFft256StageKernel {
    FUN_1800803F0,
    FUN_180080940,
    FUN_18007DB00,
    FUN_18007DDC0
}

/**
 * One ordered inner-stage invocation. Offsets are Float elements relative to
 * this 256-Float stage workspace and its twiddle table.
 */
data class S5MegpoidNativeFft256StageCall(
    val kernel: S5MegpoidNativeFft256StageKernel,
    val workOffsetFloats: Int,
    val coefficientOffsetFromBaseFloats: Int,
    val nativeLengthArgument: Int?,
    val workspaceSpanFloats: Int
) {
    init {
        require(workOffsetFloats >= 0)
        require(coefficientOffsetFromBaseFloats >= 0)
        require(nativeLengthArgument == null || nativeLengthArgument > 0)
        require(workspaceSpanFloats > 0)
        require(
            (kernel == S5MegpoidNativeFft256StageKernel.FUN_1800803F0 ||
                kernel == S5MegpoidNativeFft256StageKernel.FUN_180080940) ==
                (nativeLengthArgument != null)
        )
    }
}

/**
 * Exact call order of the non-512 branch in FUN_1800800C0.
 *
 * The supplied AI Megpoid 1024-point FUN_180081080 path enters this branch
 * with quarterSize=256 and param2=0/1. This is a routing plan only; it does
 * not execute the prepass, 16-point, or 64-point kernels.
 */
object S5MegpoidNativeFft256StageCallPlan {
    fun build(
        param2: Int,
        coefficientBaseSize: Int = 256
    ): List<S5MegpoidNativeFft256StageCall> {
        require(coefficientBaseSize >= 64) {
            "The 256-point stage requires a coefficient base of at least 64 Float entries."
        }

        val sixtyFourPrepassCoefficient = coefficientBaseSize - 32
        val sixteenKernelCoefficient = coefficientBaseSize - 8
        // The first alternate prepass uses param_5 + (param_4 - 0x40).
        val inversePrepassCoefficient = coefficientBaseSize - 64
        // In FUN_1800800C0's param2==0 tail, param_5 is advanced by
        // (param_4 - 0x80) before the final 64-Float alternate prepass.
        val tailInversePrepassCoefficient = coefficientBaseSize - 128

        fun large(
            kernel: S5MegpoidNativeFft256StageKernel,
            workOffset: Int,
            coefficientOffset: Int
        ) = S5MegpoidNativeFft256StageCall(
            kernel = kernel,
            workOffsetFloats = workOffset,
            coefficientOffsetFromBaseFloats = coefficientOffset,
            nativeLengthArgument = 0x40,
            workspaceSpanFloats = 0x40
        )

        fun small(
            kernel: S5MegpoidNativeFft256StageKernel,
            workOffset: Int
        ) = S5MegpoidNativeFft256StageCall(
            kernel = kernel,
            workOffsetFloats = workOffset,
            coefficientOffsetFromBaseFloats = sixteenKernelCoefficient,
            nativeLengthArgument = null,
            workspaceSpanFloats = 16
        )

        val calls = mutableListOf(
            large(
                S5MegpoidNativeFft256StageKernel.FUN_1800803F0,
                workOffset = 0,
                coefficientOffset = sixtyFourPrepassCoefficient
            ),
            small(S5MegpoidNativeFft256StageKernel.FUN_18007DB00, 0),
            small(S5MegpoidNativeFft256StageKernel.FUN_18007DDC0, 16),
            small(S5MegpoidNativeFft256StageKernel.FUN_18007DB00, 32),
            small(S5MegpoidNativeFft256StageKernel.FUN_18007DB00, 48),
            large(
                S5MegpoidNativeFft256StageKernel.FUN_180080940,
                workOffset = 64,
                coefficientOffset = inversePrepassCoefficient
            ),
            small(S5MegpoidNativeFft256StageKernel.FUN_18007DB00, 64),
            small(S5MegpoidNativeFft256StageKernel.FUN_18007DDC0, 80),
            small(S5MegpoidNativeFft256StageKernel.FUN_18007DB00, 96),
            small(S5MegpoidNativeFft256StageKernel.FUN_18007DDC0, 112),
            large(
                S5MegpoidNativeFft256StageKernel.FUN_1800803F0,
                workOffset = 128,
                coefficientOffset = sixtyFourPrepassCoefficient
            ),
            small(S5MegpoidNativeFft256StageKernel.FUN_18007DB00, 128),
            small(S5MegpoidNativeFft256StageKernel.FUN_18007DDC0, 144),
            small(S5MegpoidNativeFft256StageKernel.FUN_18007DB00, 160),
            small(S5MegpoidNativeFft256StageKernel.FUN_18007DB00, 176)
        )

        if (param2 == 0) {
            calls += large(
                S5MegpoidNativeFft256StageKernel.FUN_180080940,
                workOffset = 192,
                coefficientOffset = tailInversePrepassCoefficient
            )
            calls += small(S5MegpoidNativeFft256StageKernel.FUN_18007DDC0, 240)
        } else {
            calls += large(
                S5MegpoidNativeFft256StageKernel.FUN_1800803F0,
                workOffset = 192,
                coefficientOffset = sixtyFourPrepassCoefficient
            )
            calls += small(S5MegpoidNativeFft256StageKernel.FUN_18007DB00, 240)
        }

        calls += small(S5MegpoidNativeFft256StageKernel.FUN_18007DB00, 192)
        calls += small(S5MegpoidNativeFft256StageKernel.FUN_18007DDC0, 208)
        calls += small(S5MegpoidNativeFft256StageKernel.FUN_18007DB00, 224)

        return calls
    }
}
