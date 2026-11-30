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
        preStageContribution: FloatArray? = null,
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
        require((preStageContribution != null) == modelTree.preStageEnabled) {
            "A pre-stage contribution must be supplied exactly when the model enables the pre-stage operator."
        }
        require(preStageContribution == null ||
            (preStageContribution.size == modelTree.finalOutputVectorWidth &&
                preStageContribution.all { it.isFinite() })) {
            "Pre-stage contribution must match the model's finite final output width."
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
