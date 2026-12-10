package com.kmj.vea.engine

/**
 * Decoded BlockMatrix weights for the native generic frame model.
 *
 * Bias members are retained as hashed tensor references. FUN_18001e360's
 * recovered BlockMatrix construction path consumes the weight property;
 * this type does not assume or apply bias semantics elsewhere.
 */
class S5ApiFrameModelOperatorBanks internal constructor(
    val geometry: S5ApiFrameModelNativeGeometry,
    val initialOperatorBank: S5ApiBlockMatrixBank,
    val initialOperatorTensorMembers: S5ApiFrameOperatorTensorIndex,
    stageInnerOperatorBanks: List<S5ApiBlockMatrixBank>,
    stageInnerTensorMembers: List<S5ApiFrameOperatorTensorIndex>,
    stageTerminalOperatorBanks: List<S5ApiBlockMatrixBank>,
    stageTerminalTensorMembers: List<S5ApiFrameOperatorTensorIndex>
) {
    val stageInnerOperatorBanks = stageInnerOperatorBanks.toList()
    val stageInnerTensorMembers = stageInnerTensorMembers.toList()
    val stageTerminalOperatorBanks = stageTerminalOperatorBanks.toList()
    val stageTerminalTensorMembers = stageTerminalTensorMembers.toList()

    val stageCount: Int
        get() = stageInnerOperatorBanks.size

    init {
        require(stageCount == geometry.stageDelaySteps.size)
        require(stageTerminalOperatorBanks.size == stageCount)
        require(stageInnerTensorMembers.size == stageCount)
        require(stageTerminalTensorMembers.size == stageCount)
    }

    /** Adapts the prepared initial bank to the native accumulating vector call. */
    fun createInitialOperators(
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): List<S5ApiFrameVectorOperator> =
        List(initialOperatorBank.matrixCount) { matrixIndex ->
            if (initialOperatorBank.isFloat16) {
                S5ApiFrameBlockMatrix16VectorOperator(
                    matrix = initialOperatorBank.float16Matrix(matrixIndex),
                    vtableSlot = S5ApiBlockMatrixVtableSlot.OFFSET_30,
                    kernelContext = float16KernelContext
                )
            } else {
                S5ApiFrameBlockMatrix32VectorOperator(
                    matrix = initialOperatorBank.float32Matrix(matrixIndex),
                    vtableSlot = S5ApiBlockMatrixVtableSlot.OFFSET_30,
                    kernelContext = float32KernelContext
                )
            }
        }

    /**
     * Builds the per-stage pre-terminal and terminal callbacks from the
     * decoded banks. The native terminal mode is supplied by the active
     * render descriptor; it is not inferred from the model-context mode.
     *
     * This model has no stage side-input objects, so its +0x28 descriptors
     * and complementary +0x20 matrices are absent. A model with those
     * objects is rejected by the preparer until their frame-local inputs are
     * connected to the native render callback.
     */
    fun createRuntimePlans(
        nativeTerminalMode: Int,
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): List<S5ApiFrameStageRuntimePlan> {
        require(stageCount > 0)
        return List(stageCount) { stageIndex ->
            val innerBank = stageInnerOperatorBanks[stageIndex]
            val innerOperators = List(innerBank.matrixCount) { matrixIndex ->
                val vectorOperator: S5ApiFrameVectorOperator =
                    if (innerBank.isFloat16) {
                        S5ApiFrameBlockMatrix16VectorOperator(
                            matrix = innerBank.float16Matrix(matrixIndex),
                            vtableSlot = S5ApiBlockMatrixVtableSlot.OFFSET_30,
                            kernelContext = float16KernelContext
                        )
                    } else {
                        S5ApiFrameBlockMatrix32VectorOperator(
                            matrix = innerBank.float32Matrix(matrixIndex),
                            vtableSlot = S5ApiBlockMatrixVtableSlot.OFFSET_30,
                            kernelContext = float32KernelContext
                        )
                    }
                S5ApiFrameBlockMatrixStageAdapters.inner(vectorOperator)
            }
            val scratchPlan = S5ApiFrameStageScratchPlan(
                historyRingIndex = stageIndex + 1,
                channels = geometry.channelCount,
                delayStep = geometry.stageDelaySteps[stageIndex],
                innerOperators = innerOperators,
                residual = null,
                intermediateInput = null,
                intermediateOperator = null,
                sideInputs = emptyList()
            )

            val terminalBank = stageTerminalOperatorBanks[stageIndex]
            require(terminalBank.matrixCount == 1) {
                "Each native stage must have exactly one terminal matrix."
            }
            val dispatchMode =
                S5ApiFrameStageTerminalDispatchMode.fromNativeMode(nativeTerminalMode)
            val terminalOperator: S5ApiFrameStageTerminalOperator =
                if (terminalBank.isFloat16) {
                    S5ApiFrameBlockMatrix16TerminalOperator(
                        matrix = terminalBank.float16Matrix(0),
                        dispatchMode = dispatchMode,
                        kernelContext = float16KernelContext
                    )
                } else {
                    S5ApiFrameBlockMatrix32TerminalOperator(
                        matrix = terminalBank.float32Matrix(0),
                        dispatchMode = dispatchMode,
                        kernelContext = float32KernelContext
                    )
                }

            S5ApiFrameStageRuntimePlan(
                stageIndex = stageIndex,
                scratchPlan = scratchPlan,
                terminalOperator = terminalOperator
            )
        }
    }
}

/**
 * Prepares the actual initial/inner/terminal weight banks of the selected
 * generic S5API frame object. All matrix dimensions and counts come from
 * FUN_180060270's native configuration fields, not from payload lengths.
 *
 * It deliberately stops before creating a live frame session: native render
 * flags, frame-local conditioning values and audio-output integration remain
 * separate runtime inputs.
 */
object S5ApiFrameModelOperatorBankPreparer {
    fun prepare(
        modelTree: S5ApiFrameModelTreeIndex,
        geometry: S5ApiFrameModelNativeGeometry,
        storagePrecision: S5ApiBlockMatrixStoragePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5ApiFrameModelOperatorBanks {
        require(modelTree.stages.size == geometry.stageDelaySteps.size) {
            "Frame-model stage count does not match native stage-delay count."
        }
        val inputWidths = geometry.initialInputFeatureWidths.distinct()
        require(inputWidths.size == 1) {
            "The current BlockMatrix bank loader requires one shared initial input width."
        }

        val initialNode = modelTree.initialOperatorBankNode
        val initialMembers = S5ApiFrameOperatorTensorIndex.from(initialNode)
        val initialBank = S5ApiFrameOperatorBankLoader.load(
            operatorNode = initialNode,
            rowCount = geometry.channelCount,
            columnCount = inputWidths.single(),
            matrixCount = geometry.initialOperatorCount,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder
        )

        val innerBanks = ArrayList<S5ApiBlockMatrixBank>(modelTree.stages.size)
        val innerMembers = ArrayList<S5ApiFrameOperatorTensorIndex>(modelTree.stages.size)
        val terminalBanks = ArrayList<S5ApiBlockMatrixBank>(modelTree.stages.size)
        val terminalMembers = ArrayList<S5ApiFrameOperatorTensorIndex>(modelTree.stages.size)
        val scratchWidth = Math.multiplyExact(geometry.channelCount, 2)

        modelTree.stages.forEach { stage ->
            require(stage.sideInputNodeOrNull() == null) {
                "This prepared Megpoid frame path has no native side-input frame adapter."
            }
            val innerNode = stage.innerOperatorBankNode()
            val innerIndex = S5ApiFrameOperatorTensorIndex.from(innerNode)
            val innerBank = S5ApiFrameOperatorBankLoader.load(
                operatorNode = innerNode,
                rowCount = scratchWidth,
                columnCount = geometry.channelCount,
                matrixCount = geometry.innerOperatorCount,
                storagePrecision = storagePrecision,
                float16Encoder = float16Encoder,
                tensorDecoder = tensorDecoder
            )
            innerMembers += innerIndex
            innerBanks += innerBank

            val terminalNode = stage.terminalOperatorNode()
            val terminalIndex = S5ApiFrameOperatorTensorIndex.from(terminalNode)
            val terminalBank = S5ApiFrameOperatorBankLoader.load(
                operatorNode = terminalNode,
                rowCount = geometry.finalOutputVectorWidth,
                columnCount = geometry.channelCount,
                matrixCount = 1,
                storagePrecision = storagePrecision,
                float16Encoder = float16Encoder,
                tensorDecoder = tensorDecoder
            )
            terminalMembers += terminalIndex
            terminalBanks += terminalBank
        }

        return S5ApiFrameModelOperatorBanks(
            geometry = geometry,
            initialOperatorBank = initialBank,
            initialOperatorTensorMembers = initialMembers,
            stageInnerOperatorBanks = innerBanks,
            stageInnerTensorMembers = innerMembers,
            stageTerminalOperatorBanks = terminalBanks,
            stageTerminalTensorMembers = terminalMembers
        )
    }
}
