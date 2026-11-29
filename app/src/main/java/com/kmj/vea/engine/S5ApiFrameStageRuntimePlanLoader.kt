package com.kmj.vea.engine

/**
 * One fully decoded nested stage: the native history/scratch plan plus the
 * terminal matrix operation stored at record +0x30.
 */
data class S5ApiFrameStageRuntimePlan(
    val stageIndex: Int,
    val scratchPlan: S5ApiFrameStageScratchPlan,
    val terminalOperator: S5ApiFrameStageTerminalOperator
)

/**
 * Builds one executable native stage plan directly from its JSON model node.
 *
 * This joins three independently traced pieces:
 * - stage inner operator bank: rows 2*C, columns C, explicit matrix count;
 * - optional side-input and complementary +0x20 matrix;
 * - terminal matrix: rows finalOutputVectorWidth, columns C, count one.
 *
 * Delay step, history ring index, matrix count, and frame-local intermediate
 * input are state/runtime values, not inferred from tensor payload length.
 */
object S5ApiFrameStageRuntimePlanLoader {
    fun load(
        stage: S5ApiFrameModelTreeIndex.StageNode,
        historyRingIndex: Int,
        channels: Int,
        delayStep: Int,
        innerOperatorCount: Int,
        timelineRowCount: Int,
        sideInputRanges: List<S5ApiFrameSideInputRange>,
        nativeMode: Int,
        finalOutputVectorWidth: Int,
        storagePrecision: S5ApiBlockMatrixStoragePrecision,
        intermediateInput: FloatArray? = null,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): S5ApiFrameStageRuntimePlan {
        require(historyRingIndex >= 0 && channels > 0 && delayStep >= 0) {
            "Stage history and channel geometry must be valid."
        }
        val innerOperators = S5ApiFrameStageInnerOperatorBankLoader.load(
            stage = stage,
            channels = channels,
            innerOperatorCount = innerOperatorCount,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder,
            float16KernelContext = float16KernelContext,
            float32KernelContext = float32KernelContext
        )

        val conditioning = S5ApiFrameStageConditioningLoader.loadOrNull(
            stage = stage,
            featureWidth = Math.multiplyExact(channels, 2),
            timelineRowCount = timelineRowCount,
            ranges = sideInputRanges,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder
        )

        val scratchPlan = if (conditioning != null) {
            conditioning.createScratchPlan(
                historyRingIndex = historyRingIndex,
                channels = channels,
                delayStep = delayStep,
                innerOperators = innerOperators,
                intermediateInput = intermediateInput,
                float16KernelContext = float16KernelContext,
                float32KernelContext = float32KernelContext
            )
        } else {
            require(sideInputRanges.isEmpty()) {
                "Side-input ranges were supplied for a stage with no side-input node."
            }
            require(intermediateInput == null || intermediateInput.isEmpty()) {
                "An intermediate input was supplied for a stage without a +0x20 matrix."
            }
            S5ApiFrameStageScratchPlan(
                historyRingIndex = historyRingIndex,
                channels = channels,
                delayStep = delayStep,
                innerOperators = innerOperators,
                residual = null,
                intermediateInput = null,
                intermediateOperator = null,
                sideInputs = emptyList()
            )
        }

        val terminalOperator = S5ApiFrameStageTerminalOperatorLoader.load(
            stage = stage,
            channels = channels,
            finalOutputVectorWidth = finalOutputVectorWidth,
            nativeMode = nativeMode,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder,
            float16KernelContext = float16KernelContext,
            float32KernelContext = float32KernelContext
        )

        return S5ApiFrameStageRuntimePlan(
            stageIndex = stage.index,
            scratchPlan = scratchPlan,
            terminalOperator = terminalOperator
        )
    }
}
