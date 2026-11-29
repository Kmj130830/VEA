package com.kmj.vea.engine

/**
 * Loads the root initial-operator bank from the model tree.
 *
 * FUN_18001e360 initializes each matrix with
 * rows = outputFeatures, columns = inputFeatures, matrixCount = initialOperatorCount.
 * The x64 factory receives (param5=inputFeatures, param6=outputFeatures).
 *
 * The count and geometry come from the active frame-state, not from guessing
 * from the flattened tensor length.
 */
object S5ApiFrameInitialOperatorBankLoader {
    fun load(
        modelTree: S5ApiFrameModelTreeIndex,
        inputFeatures: Int,
        outputFeatures: Int,
        initialOperatorCount: Int,
        storagePrecision: S5ApiBlockMatrixStoragePrecision,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): List<S5ApiFrameVectorOperator> {
        require(inputFeatures > 0 && outputFeatures > 0 && initialOperatorCount > 0) {
            "Initial operator bank geometry must be positive."
        }
        val bank = S5ApiFrameOperatorBankLoader.load(
            operatorNode = modelTree.initialOperatorBankNode,
            rowCount = outputFeatures,
            columnCount = inputFeatures,
            matrixCount = initialOperatorCount,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder
        )
        return List(initialOperatorCount) { matrixIndex ->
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
        }
    }
}

/**
 * Executes the initial history ring and initial operator bank in
 * FUN_180076080, producing the C-wide frame that is appended to the first
 * nested-stage history ring by S5ApiFrameStageSequenceExecutor.
 *
 * Native order:
 * 1. append the input frame to workspace ring 0;
 * 2. for each initial operator, read delay age = operator index;
 * 3. invoke BlockMatrix vtable +0x30 and accumulate into one zeroed output;
 * 4. add the optional initial residual vector when the enclosing state has
 *    enabled its initial residual flag.
 *
 * The returned frame is not appended to the nested-stage ring here. The
 * existing sequence executor owns that append, so the two rings advance once.
 */
object S5ApiFrameInitialInputExecutor {
    @Synchronized
    fun execute(
        workspace: S5ApiFrameHistoryWorkspace,
        layout: S5ApiFrameHistoryWorkspaceLayout,
        inputFrame: FloatArray,
        initialOperators: List<S5ApiFrameVectorOperator>,
        initialResidual: FloatArray? = null
    ): FloatArray {
        require(layout.stageCount > 0) {
            "The native frame state has no nested stages."
        }
        require(workspace.ringCount == layout.ringSpecs.size) {
            "Workspace ring count does not match the native frame-state layout."
        }
        require(inputFrame.size == layout.ringSpecs[0].elementCount) {
            "Initial input frame width does not match native ring 0."
        }
        require(inputFrame.all { it.isFinite() }) {
            "Initial input frame contains a non-finite value."
        }
        require(initialOperators.size == layout.initialOperatorCount) {
            "Expected " + layout.initialOperatorCount +
                " initial operators, got " + initialOperators.size + "."
        }
        val outputWidth = layout.ringSpecs[1].elementCount
        initialOperators.forEachIndexed { index, operator ->
            require(operator.inputFeatures == inputFrame.size) {
                "Initial operator " + index + " input width does not match ring 0."
            }
            require(operator.outputFeatures == outputWidth) {
                "Initial operator " + index + " output width does not match the first stage ring."
            }
        }
        require(initialResidual == null || initialResidual.size == outputWidth) {
            "Enabled initial residual must contain exactly " + outputWidth + " values."
        }
        require(initialResidual == null || initialResidual.all { it.isFinite() }) {
            "Initial residual contains a non-finite value."
        }

        workspace.append(0, inputFrame)
        val output = FloatArray(outputWidth)
        for (operatorIndex in initialOperators.indices) {
            val delayedInput = workspace.readDelayed(0, operatorIndex)
            val projected = initialOperators[operatorIndex].project(delayedInput)
            require(projected.size == outputWidth && projected.all { it.isFinite() }) {
                "Initial operator " + operatorIndex + " returned an invalid output vector."
            }
            for (feature in output.indices) output[feature] += projected[feature]
            require(output.all { it.isFinite() }) {
                "Initial operator accumulation produced a non-finite value."
            }
        }

        initialResidual?.let { residual ->
            for (feature in output.indices) output[feature] += residual[feature]
        }
        require(output.all { it.isFinite() }) {
            "Initial projection plus residual produced a non-finite frame."
        }
        return output
    }
}
