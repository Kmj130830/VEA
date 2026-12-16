package com.kmj.vea.engine

/**
 * One complete VTMG model-frame result.
 *
 * [stageSequence] preserves each stage's pre-terminal scratch for diagnostics;
 * [terminalSequence] is the final activated feature vector for this frame.
 * Neither value is an acoustic spectrum or PCM block.
 */
data class S5ApiFrameStageFrameResult(
    val stageSequence: S5ApiFrameStageSequenceResult,
    val terminalSequence: S5ApiFrameTerminalSequenceResult
)

/**
 * Composes the two recovered per-frame VTMG stage passes in native order:
 *
 * 1. Execute each nested stage's history, inner operators, residual/side-input
 *    additions and first-C activation.
 * 2. Dispatch each stage's +0x30 terminal matrix into the shared frame vector.
 * 3. Apply the optional pre-stage contribution and the native final activation.
 *
 * The workspace remains caller-owned and stateful across frames. Reset it at
 * utterance boundaries; this adapter does not infer model frame timing,
 * side-input row selectors, or the upstream frame-conditioning features.
 */
object S5ApiFrameStageFrameExecutor {
    @Synchronized
    fun execute(
        workspace: S5ApiFrameHistoryWorkspace,
        layout: S5ApiFrameHistoryWorkspaceLayout,
        preparedStageFrame: FloatArray,
        runtimePlans: List<S5ApiFrameStageRuntimePlan>,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialOutputFrame: FloatArray,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        preStageContribution: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false
    ): S5ApiFrameStageFrameResult {
        require(runtimePlans.size == layout.stageCount) {
            "Expected ${layout.stageCount} runtime stage plans, got ${runtimePlans.size}."
        }
        require(runtimePlans.isNotEmpty()) {
            "A native frame-stage pass must contain at least one runtime stage."
        }

        runtimePlans.forEachIndexed { index, plan ->
            require(plan.stageIndex == index) {
                "Runtime stage plan at index $index declares stageIndex ${plan.stageIndex}."
            }
        }

        // Validate the terminal side before the sequence executor appends to
        // persistent history. A mismatched output mode or frame shape must not
        // leave the workspace one frame ahead of the render context.
        val dispatchMode = S5ApiFrameStageTerminalDispatchMode.fromNativeMode(nativeMode)
        val terminalOperators = runtimePlans.map { it.terminalOperator }
        val firstTerminal = terminalOperators.first()
        require(firstTerminal.dispatchMode == dispatchMode) {
            "Terminal operator dispatch mode does not match native mode $nativeMode."
        }
        require(initialOutputFrame.size == firstTerminal.outputFeatures) {
            "Initial terminal output must contain exactly ${firstTerminal.outputFeatures} logical values."
        }
        require(initialOutputFrame.all { it.isFinite() }) {
            "Initial terminal output contains a non-finite value."
        }
        require(preStageContribution == null ||
            (preStageContribution.size == firstTerminal.outputFeatures &&
                preStageContribution.all { it.isFinite() })) {
            "Pre-stage contribution must contain one finite value per final output feature."
        }

        terminalOperators.forEachIndexed { index, operator ->
            require(operator.dispatchMode == dispatchMode) {
                "Terminal operator $index uses a different native dispatch mode."
            }
            require(operator.inputFeatures.toLong() * 2L ==
                runtimePlans[index].scratchPlan.scratchWidth.toLong()) {
                "Terminal operator $index input width does not match its stage scratch."
            }
            require(operator.outputFeatures == firstTerminal.outputFeatures &&
                operator.paddedOutputFeatures == firstTerminal.paddedOutputFeatures) {
                "All stage terminal operators must share one output-vector geometry."
            }
        }

        val stageSequence = S5ApiFrameStageSequenceExecutor.execute(
            workspace = workspace,
            layout = layout,
            preparedStageFrame = preparedStageFrame,
            stagePlans = runtimePlans.map { it.scratchPlan },
            sideInputRowIndicesByStage = sideInputRowIndicesByStage
        )
        val terminalSequence = S5ApiFrameTerminalSequenceExecutor.execute(
            stageSequence = stageSequence,
            terminalOperators = terminalOperators,
            nativeMode = nativeMode,
            finalActivationSelector = finalActivationSelector,
            initialOutputFrame = initialOutputFrame,
            preStageContribution = preStageContribution,
            capLeakyReluAtFour = capLeakyReluAtFour
        )
        return S5ApiFrameStageFrameResult(
            stageSequence = stageSequence,
            terminalSequence = terminalSequence
        )
    }
}
