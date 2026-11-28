package com.kmj.vea.engine

/**
 * One (startRow, rowCount) pair from the native frame-state range table at
 * state +0x44. Ranges select rows materialized as stage +0x28 side inputs.
 */
data class S5ApiFrameSideInputRange(
    val startRow: Int,
    val rowCount: Int
)

/**
 * The side-input descriptors and complementary +0x20 intermediate matrix
 * constructed for one native 0x38-byte stage record.
 *
 * The native constructor:
 * - slices one +0x28 descriptor for each range in state +0x44;
 * - creates a BlockMatrix with rows = 2*C and columns =
 *   timelineRows - sum(range.rowCount);
 * - fills each matrix column with the corresponding source row that is not
 *   covered by any side-input range.
 *
 * The native frame callback later applies this matrix through vtable +0x30.
 */
class S5ApiFrameStageConditioning private constructor(
    sideInputs: List<S5ApiFrameStageSideInput>,
    val featureWidth: Int,
    val intermediateMatrix16: S5ApiBlockMatrix16?,
    val intermediateMatrix32: S5ApiBlockMatrix32?,
    uncoveredFrameIndices: IntArray
) {
    val sideInputs: List<S5ApiFrameStageSideInput> = sideInputs.toList()
    private val uncoveredIndices = uncoveredFrameIndices.copyOf()

    val intermediateColumnCount: Int
        get() = uncoveredIndices.size

    init {
        require(featureWidth > 0)
        require(sideInputs.all { it.featureWidth == featureWidth })
        require(intermediateMatrix16 == null || (
            intermediateMatrix16.layout.rowCount == featureWidth &&
                intermediateMatrix16.layout.columnCount == intermediateColumnCount
            ))
        require(intermediateMatrix32 == null || (
            intermediateMatrix32.layout.rowCount == featureWidth &&
                intermediateMatrix32.layout.columnCount == intermediateColumnCount
            ))
        require(intermediateMatrix16 == null || intermediateMatrix32 == null)
    }

    fun copyUncoveredFrameIndices(): IntArray = uncoveredIndices.copyOf()

    /**
     * Adapts the constructed +0x20 matrix to the existing stateful stage
     * callback. The native frame loop uses the accumulating vtable +0x30.
     */
    fun createIntermediateOperator(
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): S5ApiFrameStageIntermediateOperator? {
        intermediateMatrix16?.let { matrix ->
            val vectorOperator = S5ApiFrameBlockMatrix16VectorOperator(
                matrix = matrix,
                vtableSlot = S5ApiBlockMatrixVtableSlot.OFFSET_30,
                kernelContext = float16KernelContext
            )
            return S5ApiFrameBlockMatrixStageAdapters.intermediate(vectorOperator)
        }
        intermediateMatrix32?.let { matrix ->
            val vectorOperator = S5ApiFrameBlockMatrix32VectorOperator(
                matrix = matrix,
                vtableSlot = S5ApiBlockMatrixVtableSlot.OFFSET_30,
                kernelContext = float32KernelContext
            )
            return S5ApiFrameBlockMatrixStageAdapters.intermediate(vectorOperator)
        }
        return null
    }

    /**
     * Creates the executor plan for one rendered frame from this stage's
     * native conditioning descriptors. [intermediateInput] must be the
     * frame-local vector consumed by the +0x20 operator; it is intentionally
     * supplied by the caller because FUN_180076080 receives it from the
     * enclosing render-frame buffers, not from the model JSON node.
     *
     * The FUN_180060270 constructor zeroes the +0x0c residual flag and
     * +0x18 residual pointer for each 0x38-byte stage record, so this plan
     * deliberately leaves [S5ApiFrameStageScratchPlan.residual] unset.
     */
    fun createScratchPlan(
        historyRingIndex: Int,
        channels: Int,
        delayStep: Int,
        innerOperators: List<S5ApiFrameStageInnerOperator>,
        intermediateInput: FloatArray? = null,
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): S5ApiFrameStageScratchPlan {
        require(channels > 0 && channels.toLong() * 2L == featureWidth.toLong()) {
            "Stage conditioning width must equal 2 * channels."
        }
        val intermediateOperator = createIntermediateOperator(
            float16KernelContext = float16KernelContext,
            float32KernelContext = float32KernelContext
        )
        val expectedInputCount = when {
            intermediateMatrix16 != null -> intermediateMatrix16.layout.columnCount
            intermediateMatrix32 != null -> intermediateMatrix32.layout.columnCount
            else -> 0
        }
        if (expectedInputCount > 0) {
            require(intermediateOperator != null) {
                "A non-empty +0x20 matrix requires its native intermediate operator."
            }
            require(intermediateInput != null && intermediateInput.size == expectedInputCount) {
                "Stage +0x20 input must contain exactly $expectedInputCount frame-local values."
            }
            require(intermediateInput.all { it.isFinite() }) {
                "Stage +0x20 input contains a non-finite value."
            }
        } else {
            require(intermediateInput == null || intermediateInput.isEmpty()) {
                "A frame-local +0x20 input was supplied when the stage has no intermediate matrix."
            }
        }
        return S5ApiFrameStageScratchPlan(
            historyRingIndex = historyRingIndex,
            channels = channels,
            delayStep = delayStep,
            innerOperators = innerOperators,
            residual = null,
            intermediateInput = intermediateInput,
            intermediateOperator = intermediateOperator,
            sideInputs = sideInputs
        )
    }

    companion object {
        /**
         * Ports the +0x28 row-descriptor and +0x20 BlockMatrix construction
         * performed by FUN_180060270 for one stage.
         *
         * [sourceRows] is the complete row-major timeline matrix returned by
         * FUN_18005e120. Each range is copied to a separate stage side-input
         * descriptor; all timeline rows outside the union of those ranges
         * are packed, in timeline order, into the intermediate BlockMatrix.
         *
         * The matrix geometry is rows = sourceRows.featureWidth (2*C) and
         * columns = number of uncovered timeline rows. An empty complement
         * produces no intermediate matrix, matching the runtime's
         * intermediate-operator skip when its input count is zero.
         */
        fun fromNativeRanges(
            sourceRows: S5ApiFrameStageSideInput,
            ranges: List<S5ApiFrameSideInputRange>,
            storagePrecision: S5ApiBlockMatrixStoragePrecision,
            float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null
        ): S5ApiFrameStageConditioning {
            val covered = BooleanArray(sourceRows.rowCount)
            var coveredCount = 0

            ranges.forEachIndexed { rangeIndex, range ->
                require(range.startRow >= 0 && range.rowCount > 0 &&
                    range.startRow.toLong() + range.rowCount.toLong() <= sourceRows.rowCount.toLong()) {
                    "Side-input range $rangeIndex is outside the source timeline."
                }
                val end = range.startRow + range.rowCount
                for (row in range.startRow until end) {
                    require(!covered[row]) {
                        "Side-input range $rangeIndex overlaps an earlier native range at row $row."
                    }
                    covered[row] = true
                    coveredCount++
                }
            }

            val sideInputs = ranges.map { range ->
                sourceRows.sliceRows(range.startRow, range.rowCount)
            }
            val uncovered = IntArray(sourceRows.rowCount - coveredCount)
            var nextColumn = 0
            for (frameIndex in covered.indices) {
                if (!covered[frameIndex]) {
                    uncovered[nextColumn++] = frameIndex
                }
            }
            check(nextColumn == uncovered.size)

            if (uncovered.isEmpty()) {
                return S5ApiFrameStageConditioning(
                    sideInputs = sideInputs,
                    featureWidth = sourceRows.featureWidth,
                    intermediateMatrix16 = null,
                    intermediateMatrix32 = null,
                    uncoveredFrameIndices = uncovered
                )
            }

            val matrix16: S5ApiBlockMatrix16?
            val matrix32: S5ApiBlockMatrix32?
            when (storagePrecision) {
                S5ApiBlockMatrixStoragePrecision.FLOAT16 -> {
                    val encoder = requireNotNull(float16Encoder) {
                        "BlockMatrix16 intermediate construction requires the native float16 setter callback."
                    }
                    val matrix = S5ApiBlockMatrix16(
                        rowCount = sourceRows.featureWidth,
                        columnCount = uncovered.size
                    )
                    uncovered.forEachIndexed { columnIndex, frameIndex ->
                        for (featureIndex in 0 until sourceRows.featureWidth) {
                            matrix.setMappedValue(
                                rowIndex = featureIndex,
                                columnIndex = columnIndex,
                                value = sourceRows.valueAt(frameIndex, featureIndex),
                                encoder = encoder
                            )
                        }
                    }
                    matrix16 = matrix
                    matrix32 = null
                }

                S5ApiBlockMatrixStoragePrecision.FLOAT32 -> {
                    val matrix = S5ApiBlockMatrix32(
                        rowCount = sourceRows.featureWidth,
                        columnCount = uncovered.size
                    )
                    uncovered.forEachIndexed { columnIndex, frameIndex ->
                        for (featureIndex in 0 until sourceRows.featureWidth) {
                            matrix.setValue(
                                rowIndex = featureIndex,
                                columnIndex = columnIndex,
                                value = sourceRows.valueAt(frameIndex, featureIndex)
                            )
                        }
                    }
                    matrix16 = null
                    matrix32 = matrix
                }
            }

            return S5ApiFrameStageConditioning(
                sideInputs = sideInputs,
                featureWidth = sourceRows.featureWidth,
                intermediateMatrix16 = matrix16,
                intermediateMatrix32 = matrix32,
                uncoveredFrameIndices = uncovered
            )
        }
    }
}
