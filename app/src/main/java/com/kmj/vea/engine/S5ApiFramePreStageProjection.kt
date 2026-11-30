package com.kmj.vea.engine

/**
 * Optional root pre-stage projection gated by state[0x0c] and stored at
 * the constructor pointer slot param_1 +0x30 (byte offset +0xc0).
 *
 * The native constructor calls FUN_18001e360 with one matrix. Its input and
 * output dimensions are caller-state values: the matrix factory receives
 * columns as param_5 and rows as param_6. loadForFrame derives those
 * dimensions from the caller-prefix width, auxiliary history width, and
 * final output-vector width; the lower-level loadOrNull keeps them explicit.
 */
class S5ApiFramePreStageProjection internal constructor(
    private val operator: S5ApiFrameVectorOperator
) {
    val inputFeatures: Int get() = operator.inputFeatures
    val outputFeatures: Int get() = operator.outputFeatures

    /**
     * Builds FUN_180076080's prefix+history vector and applies the pre-stage
     * BlockMatrix through native vtable +0x28 (overwrite semantics).
     */
    /** Uses the model-backed auxiliary history descriptor when its native width is nonzero. */
    fun projectNativeFrameInput(
        prefixFeatures: FloatArray,
        parameterHistory: S5ApiFrameParameterHistory?,
        frameIndex: Int,
        param8: Float,
        param9: Float
    ): FloatArray {
        require(prefixFeatures.all { it.isFinite() }) {
            "Pre-stage prefix contains a non-finite feature."
        }
        val input = if (parameterHistory == null) {
            prefixFeatures.copyOf()
        } else {
            S5ApiFrameRenderInputBuilder.build(
                prefixFeatures = prefixFeatures,
                parameterHistory = parameterHistory,
                frameIndex = frameIndex,
                param8 = param8,
                param9 = param9
            )
        }
        require(input.size == inputFeatures) {
            "Pre-stage input vector contains ${input.size} values; native matrix expects $inputFeatures."
        }
        val output = operator.project(input)
        require(output.size == outputFeatures) {
            "Pre-stage operator returned an unexpected output width."
        }
        return output
    }

    fun projectNativeFrameInput(
        prefixFeatures: FloatArray,
        historyFrameMajor: FloatArray,
        historyFrameWidth: Int,
        frameIndex: Int,
        param8: Float,
        param9: Float
    ): FloatArray {
        val input = S5ApiFrameRenderInputBuilder.build(
            prefixFeatures = prefixFeatures,
            historyFrameMajor = historyFrameMajor,
            historyFrameWidth = historyFrameWidth,
            frameIndex = frameIndex,
            param8 = param8,
            param9 = param9
        )
        require(input.size == inputFeatures) {
            "Pre-stage input vector contains ${input.size} values; native matrix expects $inputFeatures."
        }
        val output = operator.project(input)
        require(output.size == outputFeatures) {
            "Pre-stage operator returned an unexpected output width."
        }
        return output
    }
}

/**
 * Optional pre-stage model-node loader. A missing optional node yields null;
 * a present node is loaded as exactly one BlockMatrix with explicitly supplied
 * geometry. The native +0x28 call overwrites the destination frame.
 */
object S5ApiFramePreStageProjectionLoader {
    /**
     * Derives the native pre-stage matrix dimensions from independently
     * recovered frame-state widths: input = caller prefix + auxiliary history
     * row width, output = final output-vector width.
     */
    fun loadForFrame(
        modelTree: S5ApiFrameModelTreeIndex,
        prefixFeatureCount: Int,
        parameterHistory: S5ApiFrameParameterHistory?,
        storagePrecision: S5ApiBlockMatrixStoragePrecision,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): S5ApiFramePreStageProjection? {
        if (!modelTree.preStageEnabled) return null
        require(prefixFeatureCount >= 0) {
            "Native pre-stage prefix feature count cannot be negative."
        }
        val auxiliaryWidth = modelTree.auxiliaryHistoryMatrixColumnCount
        if (auxiliaryWidth == 0) {
            require(parameterHistory == null) {
                "A parameter-history matrix was supplied although native state[0x0d] is zero."
            }
        } else {
            require(parameterHistory != null &&
                parameterHistory.frameWidth == auxiliaryWidth &&
                parameterHistory.frameCount == modelTree.auxiliaryHistoryMatrixRowCount) {
                "Parameter-history geometry does not match the model tree's native frame-state dimensions."
            }
        }
        val inputFeatures = prefixFeatureCount.toLong() + auxiliaryWidth.toLong()
        require(inputFeatures in 1..Int.MAX_VALUE.toLong()) {
            "Native pre-stage input width is invalid or exceeds the Kotlin array limit."
        }
        return loadOrNull(
            modelTree = modelTree,
            inputFeatures = inputFeatures.toInt(),
            outputFeatures = modelTree.finalOutputVectorWidth,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder,
            float16KernelContext = float16KernelContext,
            float32KernelContext = float32KernelContext
        )
    }

    fun loadOrNull(
        modelTree: S5ApiFrameModelTreeIndex,
        inputFeatures: Int,
        outputFeatures: Int,
        storagePrecision: S5ApiBlockMatrixStoragePrecision,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): S5ApiFramePreStageProjection? {
        if (!modelTree.preStageEnabled) return null
        val node = modelTree.optionalPreStageOperatorNode
            ?: throw IllegalArgumentException("Native pre-stage mode is enabled but its model object is missing.")
        require(inputFeatures > 0 && outputFeatures > 0) {
            "Pre-stage operator geometry must be positive."
        }
        val bank = S5ApiFrameOperatorBankLoader.load(
            operatorNode = node,
            rowCount = outputFeatures,
            columnCount = inputFeatures,
            matrixCount = 1,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder
        )
        val operator: S5ApiFrameVectorOperator =
            if (bank.isFloat16) {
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
        return S5ApiFramePreStageProjection(operator)
    }
}
