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
    val terminalSequence: S5ApiFrameTerminalSequenceResult,
    postProjectionOutput: FloatArray? = null
) {
    private val initialFrame = initialStageFrame.copyOf()
    private val projectedFrame = postProjectionOutput?.copyOf()

    init {
        require(initialFrame.isNotEmpty() && initialFrame.all { it.isFinite() })
        require(stageSequence.stageCount == terminalSequence.stageCount)
        require(projectedFrame == null || projectedFrame.all { it.isFinite() }) {
            "Post-frame projection output contains a non-finite value."
        }
    }

    /** Null when no FUN_180077520 projection stack was attached to the session. */
    fun copyPostProjectionOutput(): FloatArray? = projectedFrame?.copyOf()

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
