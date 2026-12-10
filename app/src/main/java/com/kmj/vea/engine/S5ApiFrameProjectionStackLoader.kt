package com.kmj.vea.engine

/**
 * Builds the native branch-indexed FUN_180077520 projection stack from the
 * selected frame-model object's actual hidden and final operator tables.
 *
 * Geometry comes from FUN_180060270's config lookups:
 * - hidden matrix rows = hidden width;
 * - first hidden matrix columns = frame output width;
 * - later hidden matrix columns = hidden width;
 * - final matrix rows = branch output width, columns = hidden width.
 *
 * Both hidden and final operator factories request the optional bias output
 * pointer. The matching bias tensors are decoded and applied by the
 * S5ApiFrameProjectionLayer in native projection order.
 */
object S5ApiFrameProjectionStackLoader {
    fun load(
        modelIndex: S5ApiFrameProjectionModelTreeIndex,
        branchIndex: Int,
        hiddenActivation: S5ApiFrameHiddenActivation,
        clampLeakyReluToFour: Boolean,
        finalTanhEnabled: Boolean,
        storagePrecision: S5ApiBlockMatrixStoragePrecision =
            S5ApiBlockMatrixStoragePrecision.FLOAT32,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): S5ApiFrameProjectionStack {
        val branch = modelIndex.branch(branchIndex)
        val hiddenLayers = branch.hiddenLayers.mapIndexed { layerIndex, tensorIndex ->
            val inputWidth = if (layerIndex == 0) {
                modelIndex.hiddenInputWidth
            } else {
                modelIndex.hiddenWidth
            }
            val operator = loadProjectionOperator(
                tensorIndex = tensorIndex,
                rowCount = modelIndex.hiddenWidth,
                columnCount = inputWidth,
                storagePrecision = storagePrecision,
                float16Encoder = float16Encoder,
                tensorDecoder = tensorDecoder,
                float16KernelContext = float16KernelContext,
                float32KernelContext = float32KernelContext
            )
            val bias = tensorIndex.bias?.decodeFloatArray(tensorDecoder)
            S5ApiFrameProjectionLayer(operator, bias)
        }

        val finalOperator = loadProjectionOperator(
            tensorIndex = branch.finalOperator,
            rowCount = branch.outputWidth,
            columnCount = modelIndex.hiddenWidth,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder,
            float16KernelContext = float16KernelContext,
            float32KernelContext = float32KernelContext
        )
        val finalBias = branch.finalOperator.bias?.decodeFloatArray(tensorDecoder)

        return S5ApiFrameProjectionStack(
            preOutputLayers = hiddenLayers,
            finalProjection = S5ApiFrameProjectionLayer(finalOperator, finalBias),
            hiddenActivation = hiddenActivation,
            clampLeakyReluToFour = clampLeakyReluToFour,
            finalTanhEnabled = finalTanhEnabled
        )
    }

    private fun loadProjectionOperator(
        tensorIndex: S5ApiFrameOperatorTensorIndex,
        rowCount: Int,
        columnCount: Int,
        storagePrecision: S5ApiBlockMatrixStoragePrecision,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder?,
        tensorDecoder: S5TypedTensorDecoder,
        float16KernelContext: S5ApiBlockMatrix16KernelContext,
        float32KernelContext: S5ApiBlockMatrix32KernelContext
    ): S5ApiFrameVectorOperator {
        val operatorNode = S5ModelValue.ObjectValue(
            mapOf(
                S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY to
                    S5ModelValue.StringValue(tensorIndex.weight.run {
                        // Retain the source tensor string without re-encoding.
                        copyEncodedValue()
                    })
            )
        )
        val bank = S5ApiFrameOperatorBankLoader.load(
            operatorNode = operatorNode,
            rowCount = rowCount,
            columnCount = columnCount,
            matrixCount = 1,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder
        )
        return if (bank.isFloat16) {
            S5ApiFrameBlockMatrix16VectorOperator(
                matrix = bank.float16Matrix(0),
                vtableSlot = S5ApiBlockMatrixVtableSlot.OFFSET_28,
                kernelContext = float16KernelContext
            )
        } else {
            S5ApiFrameBlockMatrix32VectorOperator(
                matrix = bank.float32Matrix(0),
                vtableSlot = S5ApiBlockMatrixVtableSlot.OFFSET_28,
                kernelContext = float32KernelContext
            )
        }
    }
}
