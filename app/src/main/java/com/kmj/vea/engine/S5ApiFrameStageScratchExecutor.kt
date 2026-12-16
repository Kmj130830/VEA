package com.kmj.vea.engine

/**
 * Operator boundary for one entry in a stage record's inner operator array.
 *
 * FUN_180076080 calls these operators in array order with a delayed history
 * frame and the same zero-initialized 2*C scratch vector. The native vtable
 * implementation owns whether/how it writes or accumulates into [scratch].
 */
fun interface S5ApiFrameStageInnerOperator {
    fun applyToScratch(delayedHistoryFrame: FloatArray, scratch: FloatArray)
}

/** The optional stage-record +0x20 operator. */
fun interface S5ApiFrameStageIntermediateOperator {
    fun applyToScratch(intermediateInput: FloatArray, scratch: FloatArray)
}

/**
 * One side-input matrix plus the row selector supplied separately by the
 * caller through FUN_180076080's param_5 integer array.
 *
 * The numeric property branch stores compact input rows as float32 values,
 * pads each native row to eight floats, and keeps the selected row index
 * separate from the matrix data descriptor.
 */
class S5ApiFrameStageSideInput(
    sourceRows: FloatArray,
    val featureWidth: Int,
    val rowCount: Int,
    val rowStrideElements: Int
) {
    private val rows = sourceRows.copyOf()

    init {
        require(featureWidth > 0) {
            "Stage side-input feature width must be positive."
        }
        require(rowCount > 0) {
            "Stage side-input row count must be positive."
        }
        require(rowStrideElements >= featureWidth) {
            "Stage side-input stride must be at least the copied feature width."
        }
        val requiredStorage = rowCount.toLong() * rowStrideElements.toLong()
        require(requiredStorage == rows.size.toLong()) {
            "Stage side-input storage must contain exactly rowCount * rowStrideElements values."
        }
        require(rows.all { it.isFinite() }) {
            "Stage side-input source storage contains a non-finite value."
        }
    }

    /**
     * Copies one contiguous row range into a descriptor, matching the
     * per-stage side-input slicing in FUN_180060270. The enclosing state
     * supplies each side input's starting row and row count separately.
     */
    fun sliceRows(startRow: Int, selectedRowCount: Int): S5ApiFrameStageSideInput {
        require(startRow >= 0 && selectedRowCount > 0 &&
            startRow.toLong() + selectedRowCount.toLong() <= rowCount.toLong()) {
            "Selected side-input rows must be a non-empty range within the source matrix."
        }
        val startOffset = startRow.toLong() * rowStrideElements.toLong()
        val endOffset = startOffset + selectedRowCount.toLong() * rowStrideElements.toLong()
        require(endOffset <= rows.size.toLong() && endOffset <= Int.MAX_VALUE.toLong()) {
            "Selected side-input row range exceeds the available storage."
        }
        return S5ApiFrameStageSideInput(
            sourceRows = rows.copyOfRange(startOffset.toInt(), endOffset.toInt()),
            featureWidth = featureWidth,
            rowCount = selectedRowCount,
            rowStrideElements = rowStrideElements
        )
    }

    /** Reads one logical feature from one padded native row. */
    internal fun valueAt(rowIndex: Int, featureIndex: Int): Float {
        require(rowIndex in 0 until rowCount) {
            "Stage side-input row index must be within 0 until $rowCount."
        }
        require(featureIndex in 0 until featureWidth) {
            "Stage side-input feature index must be within 0 until $featureWidth."
        }
        return rows[rowIndex * rowStrideElements + featureIndex]
    }

    /** Validates the row selector without touching a frame scratch buffer. */
    internal fun validateRowIndex(rowIndex: Int) {
        require(rowIndex in 0 until rowCount) {
            "Frame side-input row index must be within 0 until $rowCount."
        }
    }

    /** Accumulates the row selected for this frame by the outer param_5 array. */
    internal fun addTo(scratch: FloatArray, rowIndex: Int) {
        require(scratch.size == featureWidth) {
            "Stage side-input width $featureWidth does not match scratch width ${scratch.size}."
        }
        require(rowIndex in 0 until rowCount) {
            "Frame side-input row index must be within 0 until $rowCount."
        }
        S5ApiFrameSideInputAccumulator.addSelectedRow(
            destination = scratch,
            sourceRows = rows,
            rowIndex = rowIndex,
            rowStrideElements = rowStrideElements
        )
    }

    companion object {
        /**
         * Mirrors FUN_18005e120's type-4 property branch.
         *
         * The JSON numeric source is feature-major [feature][row]. The native
         * constructor writes a row-major [row][feature] buffer with each row
         * padded to alignUp(featureWidth, 8) floats. This is the layout later
         * consumed by the 0x18-byte frame side-input descriptors.
         */
        fun fromNativeFeatureMajorNumericRows(
            featureMajorValues: DoubleArray,
            featureWidth: Int,
            rowCount: Int
        ): S5ApiFrameStageSideInput {
            require(featureWidth > 0 && rowCount > 0) {
                "Native side-input feature width and row count must be positive."
            }
            val expectedCount = featureWidth.toLong() * rowCount.toLong()
            require(expectedCount <= Int.MAX_VALUE.toLong() &&
                expectedCount == featureMajorValues.size.toLong()) {
                "Native feature-major side-input must contain featureWidth * rowCount values."
            }
            require(featureMajorValues.all { it.isFinite() }) {
                "Native feature-major side-input contains a non-finite double."
            }

            val strideLong = (featureWidth.toLong() + 7L) and -8L
            val outputCount = strideLong * rowCount.toLong()
            require(strideLong <= Int.MAX_VALUE.toLong() &&
                outputCount <= Int.MAX_VALUE.toLong()) {
                "Native padded side-input exceeds the Kotlin array limit."
            }
            val stride = strideLong.toInt()
            val paddedRows = FloatArray(outputCount.toInt())
            for (feature in 0 until featureWidth) {
                val sourceOffset = feature * rowCount
                for (row in 0 until rowCount) {
                    val value = featureMajorValues[sourceOffset + row].toFloat()
                    require(value.isFinite()) {
                        "Native side-input double overflows float32 conversion."
                    }
                    paddedRows[row * stride + feature] = value
                }
            }
            return S5ApiFrameStageSideInput(
                sourceRows = paddedRows,
                featureWidth = featureWidth,
                rowCount = rowCount,
                rowStrideElements = stride
            )
        }

        /**
         * Float32 counterpart used by the native type-3 *F32 and *F16
         * side-input branches after typed decoding. The encoded source is
         * still feature-major [feature][row]; only the destination descriptor
         * is row-major [row][feature] with eight-float row alignment.
         */
        fun fromNativeFeatureMajorFloatRows(
            featureMajorValues: FloatArray,
            featureWidth: Int,
            rowCount: Int
        ): S5ApiFrameStageSideInput {
            require(featureWidth > 0 && rowCount > 0) {
                "Native side-input feature width and row count must be positive."
            }
            val expectedCount = featureWidth.toLong() * rowCount.toLong()
            require(expectedCount <= Int.MAX_VALUE.toLong() &&
                expectedCount == featureMajorValues.size.toLong()) {
                "Native feature-major side-input must contain featureWidth * rowCount values."
            }
            require(featureMajorValues.all { it.isFinite() }) {
                "Native feature-major side-input contains a non-finite float."
            }

            val strideLong = (featureWidth.toLong() + 7L) and -8L
            val outputCount = strideLong * rowCount.toLong()
            require(strideLong <= Int.MAX_VALUE.toLong() &&
                outputCount <= Int.MAX_VALUE.toLong()) {
                "Native padded side-input exceeds the Kotlin array limit."
            }
            val stride = strideLong.toInt()
            val paddedRows = FloatArray(outputCount.toInt())
            for (feature in 0 until featureWidth) {
                val sourceOffset = feature * rowCount
                for (row in 0 until rowCount) {
                    paddedRows[row * stride + feature] =
                        featureMajorValues[sourceOffset + row]
                }
            }
            return S5ApiFrameStageSideInput(
                sourceRows = paddedRows,
                featureWidth = featureWidth,
                rowCount = rowCount,
                rowStrideElements = stride
            )
        }

        /** Mirrors the type-4 property branch's native double-to-float32 conversion. */
        fun fromCompactNumericRows(
            compactRows: DoubleArray,
            featureWidth: Int,
            rowCount: Int
        ): S5ApiFrameStageSideInput {
            require(compactRows.all { it.isFinite() }) {
                "Compact numeric side-input contains a non-finite double."
            }
            val converted = FloatArray(compactRows.size) { index ->
                compactRows[index].toFloat()
            }
            require(converted.all { it.isFinite() }) {
                "Compact numeric side-input overflows float32 conversion."
            }
            return fromCompactNumericRows(
                compactRows = converted,
                featureWidth = featureWidth,
                rowCount = rowCount
            )
        }

        fun fromCompactNumericRows(
            compactRows: FloatArray,
            featureWidth: Int,
            rowCount: Int
        ): S5ApiFrameStageSideInput {
            require(featureWidth > 0 && rowCount > 0)
            val expectedCount = featureWidth.toLong() * rowCount.toLong()
            require(expectedCount == compactRows.size.toLong()) {
                "Compact side-input data must contain rowCount * featureWidth values."
            }
            require(compactRows.all { it.isFinite() }) {
                "Compact side-input data contains a non-finite value."
            }

            val alignedStrideLong = (featureWidth.toLong() + 7L) and -8L
            val outputCount = alignedStrideLong * rowCount.toLong()
            require(alignedStrideLong <= Int.MAX_VALUE.toLong() &&
                outputCount <= Int.MAX_VALUE.toLong()) {
                "Padded side-input storage exceeds the Kotlin array limit."
            }
            val stride = alignedStrideLong.toInt()
            val paddedRows = FloatArray(outputCount.toInt())
            for (row in 0 until rowCount) {
                compactRows.copyInto(
                    destination = paddedRows,
                    destinationOffset = row * stride,
                    startIndex = row * featureWidth,
                    endIndex = (row + 1) * featureWidth
                )
            }
            return S5ApiFrameStageSideInput(
                sourceRows = paddedRows,
                featureWidth = featureWidth,
                rowCount = rowCount,
                rowStrideElements = stride
            )
        }
    }
}

/**
 * Runtime-only inputs for one 0x38-byte stage record.
 *
 * The stage's delay step and the operator/side-input counts are values from
 * the enclosing native state, not members of the stage record. The native
 * record itself is represented separately by
 * S5ApiX64FrameStageDescriptorSnapshot.
 *
 * [residual] is present only when the record's +0x0c flag is nonzero and must
 * span the full 2*C scratch vector. [intermediateInput] is the already
 * prepared frame/control vector passed to the +0x20 operator. The operator
 * is called only when that input is non-empty.
 */
class S5ApiFrameStageScratchPlan(
    val historyRingIndex: Int,
    val channels: Int,
    val delayStep: Int,
    innerOperators: List<S5ApiFrameStageInnerOperator>,
    residual: FloatArray? = null,
    intermediateInput: FloatArray? = null,
    val intermediateOperator: S5ApiFrameStageIntermediateOperator? = null,
    sideInputs: List<S5ApiFrameStageSideInput> = emptyList()
) {
    private val innerOperatorList = innerOperators.toList()
    private val residualValues = residual?.copyOf()
    private val intermediateInputValues = intermediateInput?.copyOf()
    private val sideInputList = sideInputs.toList()

    val scratchWidth: Int

    val innerOperatorCount: Int
        get() = innerOperatorList.size

    val sideInputCount: Int
        get() = sideInputList.size

    init {
        require(historyRingIndex >= 0)
        require(channels > 0)
        require(delayStep >= 0) {
            "A valid native stage history ring requires a non-negative delay step."
        }
        val width = channels.toLong() * 2L
        require(width <= Int.MAX_VALUE.toLong()) {
            "Stage scratch vector exceeds the Kotlin FloatArray size limit."
        }
        scratchWidth = width.toInt()

        require(residualValues == null || residualValues.size == scratchWidth) {
            "Enabled stage residual must contain exactly 2 * channels values."
        }
        require(residualValues == null || residualValues.all { it.isFinite() }) {
            "Stage residual contains a non-finite value."
        }
        require(intermediateInputValues == null || intermediateInputValues.all { it.isFinite() }) {
            "Stage intermediate input contains a non-finite value."
        }
        require(intermediateInputValues == null ||
            intermediateInputValues.isEmpty() || intermediateOperator != null) {
            "A non-empty intermediate input requires the +0x20 stage operator."
        }
        require(sideInputList.all { it.featureWidth == scratchWidth }) {
            "Every stage side-input descriptor must match the full 2 * channels scratch width."
        }
    }

    internal fun delayedOperator(index: Int): S5ApiFrameStageInnerOperator =
        innerOperatorList[index]

    internal fun residualOrNull(): FloatArray? = residualValues?.copyOf()

    internal fun intermediateInputOrNull(): FloatArray? =
        intermediateInputValues?.copyOf()

    internal fun addSideInputToScratch(index: Int, scratch: FloatArray, rowIndex: Int) {
        sideInputList[index].addTo(scratch, rowIndex)
    }

    /** Validates all frame-local row selectors before any persistent ring advances. */
    internal fun validateSideInputRowIndices(rowIndices: IntArray) {
        require(rowIndices.size == sideInputList.size) {
            "Expected $sideInputCount frame side-input row indices, got ${rowIndices.size}."
        }
        sideInputList.forEachIndexed { index, sideInput ->
            sideInput.validateRowIndex(rowIndices[index])
        }
    }
}

/** Copy-isolated result of the pre-terminal portion of one native stage. */
class S5ApiFrameStageScratchResult(
    preActivationScratch: FloatArray,
    activatedScratch: FloatArray,
    val delayStep: Int,
    val innerOperatorCount: Int,
    val sideInputCount: Int
) {
    private val preActivation = preActivationScratch.copyOf()
    private val activated = activatedScratch.copyOf()

    init {
        require(preActivation.isNotEmpty() && preActivation.size == activated.size)
        require(preActivation.all { it.isFinite() } && activated.all { it.isFinite() })
        require(innerOperatorCount >= 0 && sideInputCount >= 0)
    }

    val scratchWidth: Int
        get() = activated.size

    fun copyPreActivationScratch(): FloatArray = preActivation.copyOf()

    fun copyActivatedScratch(): FloatArray = activated.copyOf()
}

/**
 * Executes the evidence-backed portion of one FUN_180076080 stage:
 *
 * 1. zero a 2*C scratch vector;
 * 2. call the stage's inner operators in order with history frames selected
 *    by (writeCursor - operatorIndex * delayStep - 1) & slotMask;
 * 3. add the optional +0x18 residual;
 * 4. call the optional +0x20 intermediate operator when input is non-empty;
 * 5. add each selected strided side-input row;
 * 6. apply sigmoid(x) * tanh(x) to the first C values only; preserve the
 *    trailing C values unchanged for the terminal operator.
 *
 * The terminal operator at +0x30 remains caller-injected because its
 * mode-dependent vtable signatures are unresolved. The execute() method
 * returns the pre-terminal scratch result; executeAndAdvanceHistory() also
 * performs the observed non-terminal ring write through the checked layout.
 */
object S5ApiFrameStageScratchExecutor {
    /**
     * Executes one stage and applies the native non-terminal history write.
     *
     * FUN_180076080 writes only the first C floats from the activated 2*C
     * scratch vector to the following stage ring, then skips this write for
     * the final stage.
     */
    @Synchronized
    fun executeAndAdvanceHistory(
        workspace: S5ApiFrameHistoryWorkspace,
        layout: S5ApiFrameHistoryWorkspaceLayout,
        stageIndex: Int,
        plan: S5ApiFrameStageScratchPlan,
        sideInputRowIndices: IntArray = IntArray(0)
    ): S5ApiFrameStageScratchResult {
        require(stageIndex in 0 until layout.stageCount)
        val expectedInputRing = layout.historyRingIndexForStage(stageIndex)
        require(plan.historyRingIndex == expectedInputRing) {
            "Stage $stageIndex must read workspace ring $expectedInputRing."
        }
        require(plan.channels == layout.ringSpecs[expectedInputRing].elementCount) {
            "Stage $stageIndex channel width does not match its native history ring."
        }
        require(plan.delayStep == layout.stageDelayStep(stageIndex)) {
            "Stage $stageIndex delay step does not match the native frame-state selector."
        }
        require(plan.innerOperatorCount == layout.stageInnerOperatorCount) {
            "Stage $stageIndex inner-operator count does not match the native frame state."
        }
        require(workspace.ringCount == layout.ringSpecs.size) {
            "Workspace ring count does not match the native frame-state layout."
        }

        val result = execute(workspace, plan, sideInputRowIndices)
        val outputRingIndex = layout.outputHistoryRingIndexAfterStage(stageIndex)
        if (outputRingIndex != null) {
            require(layout.ringSpecs[outputRingIndex].elementCount == plan.channels) {
                "The following stage history ring must store exactly C values."
            }
            val activated = result.copyActivatedScratch()
            workspace.append(outputRingIndex, activated.copyOfRange(0, plan.channels))
        }
        return result
    }

    fun execute(
        workspace: S5ApiFrameHistoryWorkspace,
        plan: S5ApiFrameStageScratchPlan,
        sideInputRowIndices: IntArray = IntArray(0)
    ): S5ApiFrameStageScratchResult {
        require(plan.historyRingIndex in 0 until workspace.ringCount) {
            "Stage input history ring index is outside the workspace."
        }

        require(sideInputRowIndices.size == plan.sideInputCount) {
            "Expected ${plan.sideInputCount} frame side-input row indices, got ${sideInputRowIndices.size}."
        }

        val scratch = FloatArray(plan.scratchWidth)

        for (operatorIndex in 0 until plan.innerOperatorCount) {
            val delayed = workspace.readDelayedWithStep(
                ringIndex = plan.historyRingIndex,
                operatorIndex = operatorIndex,
                delayStep = plan.delayStep
            )
            plan.delayedOperator(operatorIndex).applyToScratch(delayed, scratch)
            require(scratch.all { it.isFinite() }) {
                "Stage inner operator $operatorIndex produced a non-finite scratch value."
            }
        }

        val residual = plan.residualOrNull()
        if (residual != null) {
            for (index in scratch.indices) scratch[index] += residual[index]
            require(scratch.all { it.isFinite() }) {
                "Stage residual addition produced a non-finite scratch value."
            }
        }

        val intermediateInput = plan.intermediateInputOrNull()
        if (intermediateInput != null && intermediateInput.isNotEmpty()) {
            requireNotNull(plan.intermediateOperator).applyToScratch(intermediateInput, scratch)
            require(scratch.all { it.isFinite() }) {
                "Stage intermediate operator produced a non-finite scratch value."
            }
        }

        for (sideInputIndex in 0 until plan.sideInputCount) {
            plan.addSideInputToScratch(
                index = sideInputIndex,
                scratch = scratch,
                rowIndex = sideInputRowIndices[sideInputIndex]
            )
        }

        val preActivation = scratch.copyOf()
        // FUN_180076080 iterates only C values here, not the full 2*C
        // scratch width. The trailing C values remain linear for terminal
        // operator dispatch.
        val activated = scratch.copyOf()
        for (index in 0 until plan.channels) {
            activated[index] = S5ApiFrameMath.nativeStageActivation(scratch[index])
        }
        require(activated.all { it.isFinite() }) {
            "Stage fast-tanh activation produced a non-finite value."
        }

        return S5ApiFrameStageScratchResult(
            preActivationScratch = preActivation,
            activatedScratch = activated,
            delayStep = plan.delayStep,
            innerOperatorCount = plan.innerOperatorCount,
            sideInputCount = plan.sideInputCount
        )
    }
}
