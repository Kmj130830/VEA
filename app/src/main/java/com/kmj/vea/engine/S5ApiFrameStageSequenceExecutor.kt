package com.kmj.vea.engine

/**
 * Copy-isolated result of the ordered pre-terminal stage sweep in
 * FUN_180076080. The native +0x30 terminal operator is a separate dispatch
 * and is intentionally not represented as a completed spectral output.
 */
class S5ApiFrameStageSequenceResult(
    stageResults: List<S5ApiFrameStageScratchResult>
) {
    private val results = stageResults.toList()

    val stageCount: Int
        get() = results.size

    init {
        require(results.isNotEmpty()) {
            "A frame-stage sequence result must contain at least one stage."
        }
    }

    fun stageResult(stageIndex: Int): S5ApiFrameStageScratchResult {
        require(stageIndex in results.indices)
        return results[stageIndex]
    }

    fun finalStageResult(): S5ApiFrameStageScratchResult = results.last()

    fun copyStageResults(): List<S5ApiFrameStageScratchResult> = results.toList()
}

/**
 * Executes all nested frame-stage scratch stages in native order.
 *
 * The input preparedStageFrame is the C-wide frame written to the first
 * nested-stage history ring after the initial input-ring/operator path in
 * FUN_180076080. Each stage reads its own history ring with the external
 * delay selector, builds a 2*C scratch vector, and writes the first C
 * activated values to the next stage ring unless it is the final stage.
 *
 * This executor stops before the stage terminal operator at record +0x30.
 * That operator uses native vtable +0x28 in state mode 1 and +0x30 otherwise.
 * This result is therefore not a final model spectrum or PCM block.
 *
 * The workspace is not reset automatically. Its owner resets it at utterance
 * boundaries, matching the lifetime of the native frame-state object.
 */
object S5ApiFrameStageSequenceExecutor {
    @Synchronized
    fun execute(
        workspace: S5ApiFrameHistoryWorkspace,
        layout: S5ApiFrameHistoryWorkspaceLayout,
        preparedStageFrame: FloatArray,
        stagePlans: List<S5ApiFrameStageScratchPlan>,
        sideInputRowIndicesByStage: List<IntArray> = emptyList()
    ): S5ApiFrameStageSequenceResult {
        require(stagePlans.size == layout.stageCount) {
            "Expected ${layout.stageCount} native frame stages, got ${stagePlans.size}."
        }
        require(workspace.ringCount == layout.ringSpecs.size) {
            "Workspace ring count does not match the native frame-state layout."
        }
        require(layout.stageCount > 0)
        val firstStageInputRing = layout.historyRingIndexForStage(0)
        require(preparedStageFrame.size == layout.ringSpecs[firstStageInputRing].elementCount) {
            "Prepared first-stage frame width does not match the first nested history ring."
        }
        require(preparedStageFrame.all { it.isFinite() }) {
            "Prepared first-stage frame contains a non-finite value."
        }

        // An empty outer list is valid only when all stages have zero side inputs.
        val frameSideInputRows = if (sideInputRowIndicesByStage.isEmpty()) {
            List(layout.stageCount) { IntArray(0) }
        } else {
            require(sideInputRowIndicesByStage.size == layout.stageCount) {
                "Expected side-input row-index arrays for all ${layout.stageCount} stages."
            }
            sideInputRowIndicesByStage.map { it.copyOf() }
        }

        // Validate the complete frame input before appending to persistent history.
        stagePlans.forEachIndexed { stageIndex, plan ->
            validateStagePlan(workspace, layout, stageIndex, plan)
            require(frameSideInputRows[stageIndex].size == plan.sideInputCount) {
                "Stage $stageIndex requires ${plan.sideInputCount} side-input row indices, " +
                    "got ${frameSideInputRows[stageIndex].size}."
            }
        }

        layout.appendInitialStageInput(workspace, preparedStageFrame)

        val results = ArrayList<S5ApiFrameStageScratchResult>(layout.stageCount)
        for (stageIndex in stagePlans.indices) {
            results += S5ApiFrameStageScratchExecutor.executeAndAdvanceHistory(
                workspace = workspace,
                layout = layout,
                stageIndex = stageIndex,
                plan = stagePlans[stageIndex],
                sideInputRowIndices = frameSideInputRows[stageIndex]
            )
        }
        return S5ApiFrameStageSequenceResult(results)
    }

    private fun validateStagePlan(
        workspace: S5ApiFrameHistoryWorkspace,
        layout: S5ApiFrameHistoryWorkspaceLayout,
        stageIndex: Int,
        plan: S5ApiFrameStageScratchPlan
    ) {
        require(stageIndex in 0 until layout.stageCount)
        val inputRing = layout.historyRingIndexForStage(stageIndex)
        require(plan.historyRingIndex == inputRing) {
            "Stage $stageIndex must read workspace ring $inputRing."
        }
        require(plan.channels == layout.ringSpecs[inputRing].elementCount) {
            "Stage $stageIndex channel width does not match its native history ring."
        }
        require(plan.delayStep == layout.stageDelayStep(stageIndex)) {
            "Stage $stageIndex delay step does not match the native frame-state selector."
        }
        require(plan.innerOperatorCount == layout.stageInnerOperatorCount) {
            "Stage $stageIndex inner-operator count does not match the native frame state."
        }
        val outputRing = layout.outputHistoryRingIndexAfterStage(stageIndex)
        if (outputRing != null) {
            require(layout.ringSpecs[outputRing].elementCount == plan.channels) {
                "Stage $stageIndex output ring must store exactly C values."
            }
        }
        require(workspace.ringCount == layout.ringSpecs.size) {
            "Workspace ring count does not match the native frame-state layout."
        }
    }
}
