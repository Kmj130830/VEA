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
