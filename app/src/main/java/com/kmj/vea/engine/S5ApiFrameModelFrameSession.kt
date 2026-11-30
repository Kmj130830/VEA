package com.kmj.vea.engine

/**
 * Prepared streaming session for the generic S5API frame graph.
 *
 * Model-owned matrices, typed tensors, parameter history, and stage operator
 * plans are decoded once when the session is created. Each processFrame()
 * call only supplies frame-local values and advances the persistent history
 * workspace. The same session should be retained across the frames of one
 * utterance and reset at utterance boundaries.
 */
class S5ApiFrameModelFrameSession private constructor(
    val modelTree: S5ApiFrameModelTreeIndex,
    val layout: S5ApiFrameHistoryWorkspaceLayout,
    val workspace: S5ApiFrameHistoryWorkspace,
    private val initialOperators: List<S5ApiFrameVectorOperator>,
    private val stagePlans: List<S5ApiFrameStageRuntimePlan>,
    private val preStageProjection: S5ApiFramePreStageProjection?,
    private val parameterHistory: S5ApiFrameParameterHistory?,
    private val preStagePrefixFeatureCount: Int?,
    private val projectionStack: S5ApiFrameProjectionStack?
) {
    @Synchronized
    fun processFrame(
        inputFrame: FloatArray,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialTerminalOutput: FloatArray,
        preStagePrefixFeatures: FloatArray? = null,
        parameterHistoryFrameIndex: Int = 0,
        parameterHistoryParam8: Float = -1f,
        parameterHistoryParam9: Float = 0f,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        initialResidual: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false
    ): S5ApiFrameModelFrameResult {
        if (modelTree.preStageEnabled) {
            val prefix = requireNotNull(preStagePrefixFeatures) {
                "The model enables pre-stage projection but no caller prefix vector was supplied."
            }
            require(prefix.size == preStagePrefixFeatureCount) {
                "Pre-stage prefix width changed within the prepared frame session."
            }
        } else {
            require(preStagePrefixFeatures == null) {
                "A caller prefix was supplied although the model disables pre-stage projection."
            }
        }

        val frameResult = S5ApiFrameModelFrameExecutor.execute(
            modelTree = modelTree,
            workspace = workspace,
            layout = layout,
            inputFrame = inputFrame,
            initialOperators = initialOperators,
            stagePlans = stagePlans,
            nativeMode = nativeMode,
            finalActivationSelector = finalActivationSelector,
            initialTerminalOutput = initialTerminalOutput,
            preStageProjection = preStageProjection,
            preStagePrefixFeatures = preStagePrefixFeatures,
            parameterHistory = parameterHistory,
            parameterHistoryFrameIndex = parameterHistoryFrameIndex,
            parameterHistoryParam8 = parameterHistoryParam8,
            parameterHistoryParam9 = parameterHistoryParam9,
            sideInputRowIndicesByStage = sideInputRowIndicesByStage,
            initialResidual = initialResidual,
            capLeakyReluAtFour = capLeakyReluAtFour
        )
        val postProjectionOutput = projectionStack?.forward(
            frameResult.terminalSequence.copyActivatedOutput()
        )
        return S5ApiFrameModelFrameResult(
            initialStageFrame = frameResult.copyInitialStageFrame(),
            stageSequence = frameResult.stageSequence,
            terminalSequence = frameResult.terminalSequence,
            postProjectionOutput = postProjectionOutput
        )
    }

    /**
     * Executes the native caller-side sequence for one frame:
     * Dense/residual/tanh pre-projection -> Gaussian pitch tail -> this
     * session's initial-history, stage, and terminal frame graph.
     *
     * The prepared input width is checked against the native initial ring.
     * This avoids silently truncating or padding a mismatched model descriptor.
     */
    @Synchronized
    fun processProjectedFrame(
        baseFrameFeatures: FloatArray,
        preProjectionChain: S5ApiFramePreProjectionChain,
        pitchDistributionWidth: Int,
        minimumFrequencyHz: Float,
        maximumFrequencyHz: Float,
        fundamentalFrequencyHz: Float,
        pitchTailScale: Float,
        appendPitchScaleSentinel: Boolean,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialTerminalOutput: FloatArray,
        preStagePrefixFeatures: FloatArray? = null,
        parameterHistoryFrameIndex: Int = 0,
        parameterHistoryParam8: Float = -1f,
        parameterHistoryParam9: Float = 0f,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        initialResidual: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false
    ): S5ApiFrameModelFrameResult {
        val preparedInput = preProjectionChain.buildFrameInputWithPitchDistribution(
            input = baseFrameFeatures,
            distributionWidth = pitchDistributionWidth,
            minimumFrequencyHz = minimumFrequencyHz,
            maximumFrequencyHz = maximumFrequencyHz,
            fundamentalFrequencyHz = fundamentalFrequencyHz,
            tailScale = pitchTailScale,
            appendScaleSentinel = appendPitchScaleSentinel
        )
        require(preparedInput.size == initialInputFeatures) {
            "Native pre-projection produced " + preparedInput.size +
                " input features, but the prepared frame session expects " +
                initialInputFeatures + "."
        }
        return processFrame(
            inputFrame = preparedInput,
            nativeMode = nativeMode,
            finalActivationSelector = finalActivationSelector,
            initialTerminalOutput = initialTerminalOutput,
            preStagePrefixFeatures = preStagePrefixFeatures,
            parameterHistoryFrameIndex = parameterHistoryFrameIndex,
            parameterHistoryParam8 = parameterHistoryParam8,
            parameterHistoryParam9 = parameterHistoryParam9,
            sideInputRowIndicesByStage = sideInputRowIndicesByStage,
            initialResidual = initialResidual,
            capLeakyReluAtFour = capLeakyReluAtFour
        )
    }

    /**
     * Processes one frame using a pitch row precomputed by
     * S5ApiFramePitchDistributionBuilder.buildFrameMajor().
     */
    @Synchronized
    fun processProjectedFrameFromPitchMatrix(
        baseFrameFeatures: FloatArray,
        preProjectionChain: S5ApiFramePreProjectionChain,
        frameMajorPitchDistribution: FloatArray,
        pitchDistributionWidth: Int,
        pitchFrameIndex: Int,
        pitchTailScale: Float,
        appendPitchScaleSentinel: Boolean,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialTerminalOutput: FloatArray,
        preStagePrefixFeatures: FloatArray? = null,
        parameterHistoryFrameIndex: Int = 0,
        parameterHistoryParam8: Float = -1f,
        parameterHistoryParam9: Float = 0f,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        initialResidual: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false
    ): S5ApiFrameModelFrameResult {
        val preparedInput = preProjectionChain.buildFrameInputWithPitchDistributionRow(
            input = baseFrameFeatures,
            frameMajorPitchDistribution = frameMajorPitchDistribution,
            distributionWidth = pitchDistributionWidth,
            frameIndex = pitchFrameIndex,
            tailScale = pitchTailScale,
            appendScaleSentinel = appendPitchScaleSentinel
        )
        require(preparedInput.size == initialInputFeatures) {
            "Native pre-projection produced " + preparedInput.size +
                " input features, but the prepared frame session expects " +
                initialInputFeatures + "."
        }
        return processFrame(
            inputFrame = preparedInput,
            nativeMode = nativeMode,
            finalActivationSelector = finalActivationSelector,
            initialTerminalOutput = initialTerminalOutput,
            preStagePrefixFeatures = preStagePrefixFeatures,
            parameterHistoryFrameIndex = parameterHistoryFrameIndex,
            parameterHistoryParam8 = parameterHistoryParam8,
            parameterHistoryParam9 = parameterHistoryParam9,
            sideInputRowIndicesByStage = sideInputRowIndicesByStage,
            initialResidual = initialResidual,
            capLeakyReluAtFour = capLeakyReluAtFour
        )
    }

    /**
     * Executes one native frame using the event-feature row selected by the
     * recovered phone-to-frame ownership map, then appends that frame's
     * precomputed pitch-distribution row and advances this persistent session.
     *
     * Relative event start, duration and event-control arrays remain available
     * from frameAlignment, but are not appended to the feature row: their
     * consumer fields in the caller path remain separate runtime inputs.
     */
    @Synchronized
    fun processAlignedPhoneFrame(
        alignedPhoneFeatures: S5ApiFrameAlignedPhoneFeatureMatrix,
        frameAlignment: S5ApiTimedPhoneFrameAlignment,
        frameIndex: Int,
        preProjectionChain: S5ApiFramePreProjectionChain,
        frameMajorPitchDistribution: FloatArray,
        pitchDistributionWidth: Int,
        pitchTailScale: Float,
        appendPitchScaleSentinel: Boolean,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialTerminalOutput: FloatArray,
        preStagePrefixFeatures: FloatArray? = null,
        parameterHistoryFrameIndex: Int = 0,
        parameterHistoryParam8: Float = -1f,
        parameterHistoryParam9: Float = 0f,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        initialResidual: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false
    ): S5ApiFrameModelFrameResult {
        require(alignedPhoneFeatures.frameCount == frameAlignment.frameCount) {
            "Aligned phone-feature rows and native phone-frame metadata must have the same frame count."
        }
        require(pitchDistributionWidth > 0) {
            "Pitch-distribution width must be positive."
        }
        require(frameIndex in 0 until frameAlignment.frameCount) {
            "Frame index is outside the aligned phone/timing matrices."
        }
        require(frameMajorPitchDistribution.size.toLong() ==
            frameAlignment.frameCount.toLong() * pitchDistributionWidth.toLong()) {
            "Pitch-distribution matrix must have one complete row per native phone frame."
        }
        val baseFrameFeatures = alignedPhoneFeatures.frame(frameIndex)
        return processProjectedFrameFromPitchMatrix(
            baseFrameFeatures = baseFrameFeatures,
            preProjectionChain = preProjectionChain,
            frameMajorPitchDistribution = frameMajorPitchDistribution,
            pitchDistributionWidth = pitchDistributionWidth,
            pitchFrameIndex = frameIndex,
            pitchTailScale = pitchTailScale,
            appendPitchScaleSentinel = appendPitchScaleSentinel,
            nativeMode = nativeMode,
            finalActivationSelector = finalActivationSelector,
            initialTerminalOutput = initialTerminalOutput,
            preStagePrefixFeatures = preStagePrefixFeatures,
            parameterHistoryFrameIndex = parameterHistoryFrameIndex,
            parameterHistoryParam8 = parameterHistoryParam8,
            parameterHistoryParam9 = parameterHistoryParam9,
            sideInputRowIndicesByStage = sideInputRowIndicesByStage,
            initialResidual = initialResidual,
            capLeakyReluAtFour = capLeakyReluAtFour
        )
    }

    /** Clears all circular history at the start of a new utterance. */
    @Synchronized
    fun resetHistory() = workspace.reset()

    /** Immutable description of the prepared model-owned input dimensions. */
    val initialInputFeatures: Int
        get() = layout.ringSpecs[0].elementCount

    val stageCount: Int
        get() = stagePlans.size

    companion object {
        /**
         * Decodes root model data once and prepares the persistent frame
         * session. Stage-specific runtime dimensions remain explicit in
         * layout and stagePlans; they are not inferred from tensor length.
         */
        fun create(
            modelTree: S5ApiFrameModelTreeIndex,
            layout: S5ApiFrameHistoryWorkspaceLayout,
            stagePlans: List<S5ApiFrameStageRuntimePlan>,
            storagePrecision: S5ApiBlockMatrixStoragePrecision,
            preStagePrefixFeatureCount: Int? = null,
            float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
            tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
            float16KernelContext: S5ApiBlockMatrix16KernelContext =
                S5ApiBlockMatrixPortableKernels.float16Context(),
            float32KernelContext: S5ApiBlockMatrix32KernelContext =
                S5ApiBlockMatrixPortableKernels.float32Context(),
            projectionStack: S5ApiFrameProjectionStack? = null
        ): S5ApiFrameModelFrameSession {
            require(layout.stageCount > 0) {
                "A streaming S5API frame session requires at least one nested stage."
            }
            require(modelTree.stages.size == layout.stageCount) {
                "Model tree stage count does not match the native frame-state layout."
            }
            require(stagePlans.size == layout.stageCount) {
                "Expected " + layout.stageCount + " stage plans, got " + stagePlans.size + "."
            }
            require(projectionStack == null ||
                projectionStack.inputFeatures == modelTree.finalOutputVectorWidth) {
                "FUN_180077520 projection input width must match FUN_180076080 final output width."
            }
            stagePlans.forEachIndexed { index, plan ->
                require(plan.stageIndex == index) {
                    "Stage plans must follow model-tree order; expected $index, got ${plan.stageIndex}."
                }
                require(plan.terminalOperator.outputFeatures == modelTree.finalOutputVectorWidth) {
                    "Stage terminal output width does not match the model tree."
                }
            }

            val initialOperators = S5ApiFrameInitialOperatorBankLoader.load(
                modelTree = modelTree,
                inputFeatures = layout.ringSpecs[0].elementCount,
                outputFeatures = layout.ringSpecs[1].elementCount,
                initialOperatorCount = layout.initialOperatorCount,
                storagePrecision = storagePrecision,
                float16Encoder = float16Encoder,
                tensorDecoder = tensorDecoder,
                float16KernelContext = float16KernelContext,
                float32KernelContext = float32KernelContext
            )
            val parameterHistory = S5ApiFrameParameterHistoryLoader.loadOrNull(
                modelTree = modelTree,
                tensorDecoder = tensorDecoder
            )
            val preStageProjection = if (modelTree.preStageEnabled) {
                val prefixWidth = requireNotNull(preStagePrefixFeatureCount) {
                    "The model enables pre-stage projection but no prefix feature width was supplied."
                }
                require(prefixWidth >= 0) {
                    "Pre-stage prefix feature width cannot be negative."
                }
                S5ApiFramePreStageProjectionLoader.loadForFrame(
                    modelTree = modelTree,
                    prefixFeatureCount = prefixWidth,
                    parameterHistory = parameterHistory,
                    storagePrecision = storagePrecision,
                    float16Encoder = float16Encoder,
                    tensorDecoder = tensorDecoder,
                    float16KernelContext = float16KernelContext,
                    float32KernelContext = float32KernelContext
                ) ?: throw IllegalStateException(
                    "The model enables pre-stage projection but its model-backed loader returned null."
                )
            } else {
                require(preStagePrefixFeatureCount == null) {
                    "A pre-stage prefix width was supplied although the model disables pre-stage projection."
                }
                null
            }

            return S5ApiFrameModelFrameSession(
                modelTree = modelTree,
                layout = layout,
                workspace = layout.createWorkspace(),
                initialOperators = initialOperators,
                stagePlans = stagePlans.toList(),
                preStageProjection = preStageProjection,
                parameterHistory = parameterHistory,
                preStagePrefixFeatureCount = preStagePrefixFeatureCount,
                projectionStack = projectionStack
            )
        }
    }
}
