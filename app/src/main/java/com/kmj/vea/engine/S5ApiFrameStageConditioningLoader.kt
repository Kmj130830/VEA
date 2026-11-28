package com.kmj.vea.engine

/**
 * Connects a stage node from the S5API model tree to the native side-input
 * decoder and the +0x20 complementary intermediate-matrix constructor.
 */
object S5ApiFrameStageConditioningLoader {
    /**
     * Loads one stage's optional side-input object.
     *
     * Numeric arrays use the native feature-major transpose; typed strings marked
     * F32 or F16 use the recovered row-major typed path. [timelineRowCount] is
     * the full row count passed to FUN_18005e120 after the frame-state prefix
     * has been included.
     *
     * Returns null only when the stage has no side-input object and no ranges.
     */
    fun loadOrNull(
        stage: S5ApiFrameModelTreeIndex.StageNode,
        featureWidth: Int,
        timelineRowCount: Int,
        ranges: List<S5ApiFrameSideInputRange>,
        storagePrecision: S5ApiBlockMatrixStoragePrecision,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5ApiFrameStageConditioning? {
        require(featureWidth > 0 && timelineRowCount > 0) {
            "Stage side-input geometry must be positive."
        }
        val sideInputNode = stage.sideInputNodeOrNull()
        if (sideInputNode == null) {
            require(ranges.isEmpty()) {
                "A stage with no side-input object cannot consume side-input frame ranges."
            }
            return null
        }

        val payload = sideInputNode.fields[S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY]
            ?: throw IllegalArgumentException(
                "Stage side-input object is missing payload property '" +
                    S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY + "'."
            )
        val sourceRows = when (payload) {
            is S5ModelValue.ArrayValue ->
                S5ApiFrameSideInputLoader.loadNumericProperty(
                    sideInputNode = sideInputNode,
                    featureWidth = featureWidth,
                    rowCount = timelineRowCount
                )

            is S5ModelValue.StringValue ->
                S5ApiFrameSideInputLoader.loadTypedStringProperty(
                    sideInputNode = sideInputNode,
                    featureWidth = featureWidth,
                    rowCount = timelineRowCount,
                    tensorDecoder = tensorDecoder
                )

            else -> throw IllegalArgumentException(
                "Stage side-input payload must be a numeric array or a typed *F32/*F16 string."
            )
        }

        require(sourceRows.rowCount == timelineRowCount &&
            sourceRows.featureWidth == featureWidth) {
            "Decoded stage side-input geometry does not match the supplied frame-state geometry."
        }
        return S5ApiFrameStageConditioning.fromNativeRanges(
            sourceRows = sourceRows,
            ranges = ranges,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder
        )
    }
}
