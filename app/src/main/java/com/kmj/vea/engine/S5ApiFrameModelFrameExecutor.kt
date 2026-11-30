package com.kmj.vea.engine

/**
 * Copy-isolated result of one complete generic S5API frame tick.
 *
 * The initial projection result, ordered nested-stage scratch results, and
 * final terminal feature vector are kept separate so callers can inspect
 * intermediate native boundaries without confusing them with PCM/audio.
 */
class S5ApiFrameModelFrameResult(
    initialStageFrame: FloatArray,
    val stageSequence: S5ApiFrameStageSequenceResult,
    val terminalSequence: S5ApiFrameTerminalSequenceResult
) {
    private val initialFrame = initialStageFrame.copyOf()

    init {
        require(initialFrame.isNotEmpty() && initialFrame.all { it.isFinite() })
        require(stageSequence.stageCount == terminalSequence.stageCount)
    }

    fun copyInitialStageFrame(): FloatArray = initialFrame.copyOf()
}

/**
 * Orchestrates one native S5API frame tick from the root initial-operator bank
 * through nested 0x38-byte stage records and terminal projection.
 *
 * Persistent history belongs to [workspace] and is deliberately not reset
 * between calls. The owner resets it at utterance boundaries.
 */
object S5ApiFrameModelFrameExecutor {
    /**
     * Loads all root-owned model data for one frame tick, then delegates to
     * [execute]. Frame-state values that do not live in the model tree
     * (operator counts, delays, prefix vector, timeline ranges and render
     * selectors) remain explicit inputs.
     */
    @Synchronized
    fun executeModelBacked(
        modelTree: S5ApiFrameModelTreeIndex,
        workspace: S5ApiFrameHistoryWorkspace,
        layout: S5ApiFrameHistoryWorkspaceLayout,
        inputFrame: FloatArray,
        stagePlans: List<S5ApiFrameStageRuntimePlan>,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialTerminalOutput: FloatArray,
        storagePrecision: S5ApiBlockMatrixStoragePrecision,
        preStagePrefixFeatures: FloatArray? = null,
        parameterHistoryFrameIndex: Int = 0,
        parameterHistoryParam8: Float = -1f,
        parameterHistoryParam9: Float = 0f,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        initialResidual: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): S5ApiFrameModelFrameResult {
        require(workspace.ringCount == layout.ringSpecs.size) {
            "Workspace ring count does not match the native frame-state layout."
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
            val prefix = requireNotNull(preStagePrefixFeatures) {
                "The model enables pre-stage projection but no caller prefix vector was supplied."
            }
            S5ApiFramePreStageProjectionLoader.loadForFrame(
                modelTree = modelTree,
                prefixFeatureCount = prefix.size,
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
            require(preStagePrefixFeatures == null) {
                "A caller prefix was supplied although the model disables pre-stage projection."
            }
            null
        }

        return execute(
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
    }

    @Synchronized
    fun execute(
        modelTree: S5ApiFrameModelTreeIndex,
        workspace: S5ApiFrameHistoryWorkspace,
        layout: S5ApiFrameHistoryWorkspaceLayout,
        inputFrame: FloatArray,
        initialOperators: List<S5ApiFrameVectorOperator>,
        stagePlans: List<S5ApiFrameStageRuntimePlan>,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialTerminalOutput: FloatArray,
        preStageProjection: S5ApiFramePreStageProjection? = null,
        preStagePrefixFeatures: FloatArray? = null,
        parameterHistory: S5ApiFrameParameterHistory? = null,
        parameterHistoryFrameIndex: Int = 0,
        parameterHistoryParam8: Float = -1f,
        parameterHistoryParam9: Float = 0f,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        initialResidual: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false
    ): S5ApiFrameModelFrameResult {
        require(modelTree.stages.size == layout.stageCount) {
            "Model tree stage count does not match the native frame-state layout."
        }
        require(stagePlans.size == layout.stageCount) {
            "Expected " + layout.stageCount + " model-backed stage plans, got " +
                stagePlans.size + "."
        }
        require(initialOperators.size == layout.initialOperatorCount) {
            "Initial operator bank count does not match the native frame-state layout."
        }
        require(initialTerminalOutput.size == modelTree.finalOutputVectorWidth) {
            "Initial terminal output must match the model tree's final output width."
        }
        val preStageContribution = if (modelTree.preStageEnabled) {
            val projection = requireNotNull(preStageProjection) {
                "The model enables pre-stage projection but no prepared pre-stage operator was supplied."
            }
            val prefix = requireNotNull(preStagePrefixFeatures) {
                "The model enables pre-stage projection but its caller-owned prefix vector was not supplied."
            }
            require(projection.outputFeatures == modelTree.finalOutputVectorWidth) {
                "Pre-stage projection output width does not match the model's final output width."
            }
            if (modelTree.auxiliaryHistoryMatrixColumnCount == 0) {
                require(parameterHistory == null) {
                    "A parameter-history matrix was supplied although native state[0x0d] is zero."
                }
            } else {
                require(parameterHistory != null &&
                    parameterHistory.frameWidth == modelTree.auxiliaryHistoryMatrixColumnCount &&
                    parameterHistory.frameCount == modelTree.auxiliaryHistoryMatrixRowCount) {
                    "Parameter-history geometry does not match the model's native frame-state dimensions."
                }
            }
            projection.projectNativeFrameInput(
                prefixFeatures = prefix,
                parameterHistory = parameterHistory,
                frameIndex = parameterHistoryFrameIndex,
                param8 = parameterHistoryParam8,
                param9 = parameterHistoryParam9
            ).also { contribution ->
                require(contribution.size == modelTree.finalOutputVectorWidth &&
                    contribution.all { it.isFinite() }) {
                    "Pre-stage projection produced an invalid final-output contribution."
                }
            }
        } else {
            require(preStageProjection == null &&
                preStagePrefixFeatures == null &&
                parameterHistory == null) {
                "Pre-stage inputs were supplied although the model disables the pre-stage operator."
            }
            null
        }
        stagePlans.forEachIndexed { index, plan ->
            require(plan.stageIndex == index) {
                "Stage runtime plans must be in model-tree order; expected stage " +
                    index + ", got " + plan.stageIndex + "."
            }
            require(plan.terminalOperator.outputFeatures == modelTree.finalOutputVectorWidth) {
                "Stage terminal output width does not match the model tree."
            }
        }

        val initialStageFrame = S5ApiFrameInitialInputExecutor.execute(
            workspace = workspace,
            layout = layout,
            inputFrame = inputFrame,
            initialOperators = initialOperators,
            initialResidual = initialResidual
        )
        val stageSequence = S5ApiFrameStageSequenceExecutor.execute(
            workspace = workspace,
            layout = layout,
            preparedStageFrame = initialStageFrame,
            stagePlans = stagePlans.map { it.scratchPlan },
            sideInputRowIndicesByStage = sideInputRowIndicesByStage
        )
        val terminalSequence = S5ApiFrameTerminalSequenceExecutor.execute(
            stageSequence = stageSequence,
            terminalOperators = stagePlans.map { it.terminalOperator },
            nativeMode = nativeMode,
            finalActivationSelector = finalActivationSelector,
            initialOutputFrame = initialTerminalOutput,
            preStageContribution = preStageContribution,
            capLeakyReluAtFour = capLeakyReluAtFour
        )
        return S5ApiFrameModelFrameResult(
            initialStageFrame = initialStageFrame,
            stageSequence = stageSequence,
            terminalSequence = terminalSequence
        )
    }
}
