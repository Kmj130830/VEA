package com.kmj.vea.engine

/**
 * Adapts an Android-owned BlockMatrix32 instance to the generic S5API
 * vector-operator boundary used by FUN_180076080/FUN_180077520.
 *
 * The matrix is constructed with rows = output features and columns = input
 * features. The native matrix kernel writes the padded tail extent, so this
 * adapter owns a padded temporary and returns only the logical output rows.
 *
 * The native vtable slot is explicit: +0x28 overwrites while +0x30 accumulates.
 * The default kernel context is the portable Android scalar implementation.
 */
class S5ApiFrameBlockMatrix32VectorOperator(
    private val matrix: S5ApiBlockMatrix32,
    private val vtableSlot: S5ApiBlockMatrixVtableSlot,
    private val kernelContext: S5ApiBlockMatrix32KernelContext =
        S5ApiBlockMatrixPortableKernels.float32Context()
) : S5ApiFrameVectorOperator {
    override val inputFeatures: Int
        get() = matrix.layout.columnCount

    override val outputFeatures: Int
        get() = matrix.layout.rowCount

    override fun project(input: FloatArray): FloatArray {
        require(input.size == inputFeatures) {
            "BlockMatrix32 vector input must contain exactly $inputFeatures values."
        }
        val paddedOutputRows =
            matrix.layout.lastBlockBaseRow + matrix.layout.lastBlockWidth
        val paddedOutput = FloatArray(paddedOutputRows)
        matrix.dispatch(
            input = input,
            output = paddedOutput,
            slot = vtableSlot,
            kernelContext = kernelContext
        )
        return paddedOutput.copyOf(outputFeatures)
    }
}

/**
 * BlockMatrix16 equivalent of the vector-operator adapter. Native kernels
 * decode raw IEEE binary16 weights to float32, and the output vector remains
 * float32. The caller supplies the explicit vtable operation and may inject a
 * context other than the portable scalar fallback.
 */
class S5ApiFrameBlockMatrix16VectorOperator(
    private val matrix: S5ApiBlockMatrix16,
    private val vtableSlot: S5ApiBlockMatrixVtableSlot,
    private val kernelContext: S5ApiBlockMatrix16KernelContext =
        S5ApiBlockMatrixPortableKernels.float16Context()
) : S5ApiFrameVectorOperator {
    override val inputFeatures: Int
        get() = matrix.layout.columnCount

    override val outputFeatures: Int
        get() = matrix.layout.rowCount

    override fun project(input: FloatArray): FloatArray {
        require(input.size == inputFeatures) {
            "BlockMatrix16 vector input must contain exactly $inputFeatures values."
        }
        val paddedOutputRows =
            matrix.layout.lastBlockBaseRow + matrix.layout.lastBlockWidth
        val paddedOutput = FloatArray(paddedOutputRows)
        matrix.dispatch(
            input = input,
            output = paddedOutput,
            slot = vtableSlot,
            kernelContext = kernelContext
        )
        return paddedOutput.copyOf(outputFeatures)
    }
}
