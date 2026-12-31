package com.kmj.vea.engine

/**
 * Execution strategy for S5API FUN_1800c72d0.
 * The strategy receives the raw, untransposed model-backed weights through
 * the prepared stage; it must preserve channel-major input/output layout.
 */
fun interface S5MegpoidAlternateProjectionKernel {
    fun project(
        stage: S5MegpoidAlternateTemporalProjection,
        input: FloatArray,
        inputPositions: Int,
        gemm: S5MegpoidGemmKernel
    ): FloatArray
}

/** Portable scalar reference used by host tests and when the JNI library is absent. */
object ReferenceS5MegpoidAlternateProjectionKernel : S5MegpoidAlternateProjectionKernel {
    override fun project(
        stage: S5MegpoidAlternateTemporalProjection,
        input: FloatArray,
        inputPositions: Int,
        gemm: S5MegpoidGemmKernel
    ): FloatArray = stage.project(input, inputPositions, gemm)
}

/** Exact native C72D0 port: endpoint interpolation, three-tap windows, GEMM and bias. */
object NativeS5MegpoidAlternateProjectionKernel : S5MegpoidAlternateProjectionKernel {
    override fun project(
        stage: S5MegpoidAlternateTemporalProjection,
        input: FloatArray,
        inputPositions: Int,
        gemm: S5MegpoidGemmKernel
    ): FloatArray = stage.projectNative(input, inputPositions)
}

/**
 * Android prefers the verified JNI operator. Host-side JVM tests retain the
 * scalar reference path because the Android ARM64 shared library is not
 * available in the host test process. Callers may always inject a strategy.
 */
object DefaultS5MegpoidAlternateProjectionKernel : S5MegpoidAlternateProjectionKernel {
    override fun project(
        stage: S5MegpoidAlternateTemporalProjection,
        input: FloatArray,
        inputPositions: Int,
        gemm: S5MegpoidGemmKernel
    ): FloatArray = if (NativeS5TensorBridge.isLoaded) {
        NativeS5MegpoidAlternateProjectionKernel.project(
            stage, input, inputPositions, gemm
        )
    } else {
        ReferenceS5MegpoidAlternateProjectionKernel.project(
            stage, input, inputPositions, gemm
        )
    }
}
