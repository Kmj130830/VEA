package com.kmj.vea.engine

/**
 * Loads a stage's native inner-operator bank from the proven stage object.
 *
 * FUN_18001e360 receives rowCount=2*C, columnCount=C and the enclosing
 * frame-state inner-operator count. Each resulting matrix is invoked through
 * vtable +0x30 because the frame executor accumulates every projection into
 * its shared 2*C scratch vector.
 *
 * The matrix count is intentionally supplied from the active native frame
 * state; it is not guessed from the payload element count.
 */
object S5ApiFrameStageInnerOperatorBankLoader {
    fun load(
        stage: S5ApiFrameModelTreeIndex.StageNode,
        channels: Int,
        innerOperatorCount: Int,
        storagePrecision: S5ApiBlockMatrixStoragePrecision,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): List<S5ApiFrameStageInnerOperator> {
        require(channels > 0 && innerOperatorCount > 0) {
            "Stage inner-operator geometry must be positive."
        }
        val scratchWidth = channels.toLong() * 2L
        require(scratchWidth <= Int.MAX_VALUE.toLong()) {
            "Stage scratch width exceeds the supported array size."
        }
        val bank = S5ApiFrameOperatorBankLoader.load(
            operatorNode = stage.innerOperatorBankNode(),
            rowCount = scratchWidth.toInt(),
            columnCount = channels,
            matrixCount = innerOperatorCount,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder
        )
        return List(innerOperatorCount) { matrixIndex ->
            val vectorOperator: S5ApiFrameVectorOperator =
                if (bank.isFloat16) {
                    S5ApiFrameBlockMatrix16VectorOperator(
                        matrix = bank.float16Matrix(matrixIndex),
                        vtableSlot = S5ApiBlockMatrixVtableSlot.OFFSET_30,
                        kernelContext = float16KernelContext
                    )
                } else {
                    S5ApiFrameBlockMatrix32VectorOperator(
                        matrix = bank.float32Matrix(matrixIndex),
                        vtableSlot = S5ApiBlockMatrixVtableSlot.OFFSET_30,
                        kernelContext = float32KernelContext
                    )
                }
            S5ApiFrameBlockMatrixStageAdapters.inner(vectorOperator)
        }
    }
}
