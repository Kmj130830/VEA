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
        require(initialTerminalOutput.all { it.isFinite() }) {
            "Initial terminal output contains a non-finite value."
        }

        // Validate every caller-controlled frame selector and terminal
        // contract before the initial input executor advances ring zero.
        // Otherwise a late terminal-mode/side-input error can leave the
        // persistent history one frame ahead even though processFrame failed.
        require(layout.stageCount > 0) {
            "The native frame state has no nested stages."
        }
        require(workspace.ringCount == layout.ringSpecs.size) {
            "Workspace ring count does not match the native frame-state layout."
        }
        require(inputFrame.size == layout.ringSpecs[0].elementCount &&
            inputFrame.all { it.isFinite() }) {
            "Initial input frame must match native ring zero and contain only finite values."
        }
        require(initialResidual == null ||
            (initialResidual.size == layout.ringSpecs[1].elementCount &&
                initialResidual.all { it.isFinite() })) {
            "Initial residual must match the first stage width and contain only finite values."
        }
        initialOperators.forEachIndexed { index, operator ->
            require(operator.inputFeatures == inputFrame.size &&
                operator.outputFeatures == layout.ringSpecs[1].elementCount) {
                "Initial operator $index geometry does not match the native history rings."
            }
        }

        val expectedDispatch = S5ApiFrameStageTerminalDispatchMode.fromNativeMode(nativeMode)
        val firstTerminal = stagePlans.first().terminalOperator
        require(firstTerminal.dispatchMode == expectedDispatch) {
            "Terminal operator dispatch mode does not match native mode $nativeMode."
        }
        stagePlans.forEachIndexed { index, plan ->
            val inputRing = layout.historyRingIndexForStage(index)
            require(plan.stageIndex == index &&
                plan.scratchPlan.historyRingIndex == inputRing &&
                plan.scratchPlan.channels == layout.ringSpecs[inputRing].elementCount &&
                plan.scratchPlan.delayStep == layout.stageDelayStep(index) &&
                plan.scratchPlan.innerOperatorCount == layout.stageInnerOperatorCount) {
                "Stage runtime plan $index does not match the native history layout."
            }
            val terminal = plan.terminalOperator
            require(terminal.dispatchMode == expectedDispatch) {
                "Terminal operator $index uses a different native dispatch mode."
            }
            require(terminal.inputFeatures.toLong() * 2L ==
                plan.scratchPlan.scratchWidth.toLong()) {
                "Terminal operator $index input width does not match its stage scratch."
            }
            require(terminal.outputFeatures == modelTree.finalOutputVectorWidth &&
                terminal.outputFeatures == firstTerminal.outputFeatures &&
                terminal.paddedOutputFeatures == firstTerminal.paddedOutputFeatures) {
                "Stage terminal $index output geometry does not match the model tree."
            }
        }

        val sideRows = if (sideInputRowIndicesByStage.isEmpty()) {
            List(layout.stageCount) { IntArray(0) }
        } else {
            require(sideInputRowIndicesByStage.size == layout.stageCount) {
                "Expected side-input row selectors for all ${layout.stageCount} stages."
            }
            sideInputRowIndicesByStage.map(IntArray::copyOf)
        }
        stagePlans.forEachIndexed { index, plan ->
            plan.scratchPlan.validateSideInputRowIndices(sideRows[index])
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
            sideInputRowIndicesByStage = sideRows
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
