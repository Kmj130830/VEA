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
 */
class S5ApiFrameStageSideInput(
    sourceRows: FloatArray,
    val rowIndex: Int,
    val rowStrideElements: Int
) {
    private val rows = sourceRows.copyOf()

    init {
        require(rowIndex >= 0) { "Stage side-input row index must be non-negative." }
        require(rowStrideElements > 0) { "Stage side-input row stride must be positive." }
        require(rows.isNotEmpty()) { "Stage side-input source storage cannot be empty." }
        require(rows.all { it.isFinite() }) {
            "Stage side-input source storage contains a non-finite value."
        }
    }

    internal fun addTo(scratch: FloatArray) {
        S5ApiFrameSideInputAccumulator.addSelectedRow(
            destination = scratch,
            sourceRows = rows,
            rowIndex = rowIndex,
            rowStrideElements = rowStrideElements
        )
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
    }

    internal fun delayedOperator(index: Int): S5ApiFrameStageInnerOperator =
        innerOperatorList[index]

    internal fun residualOrNull(): FloatArray? = residualValues?.copyOf()

    internal fun intermediateInputOrNull(): FloatArray? =
        intermediateInputValues?.copyOf()

    internal fun sideInput(index: Int): S5ApiFrameStageSideInput =
        sideInputList[index]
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
 * 6. apply the native fast-tanh transform element-wise.
 *
 * The terminal operator at +0x30 and workspace history-ring write are
 * intentionally left to the caller: their mode-specific vtable signatures
 * and per-stage workspace ownership have not yet been fully ported.
 */
object S5ApiFrameStageScratchExecutor {
    fun execute(
        workspace: S5ApiFrameHistoryWorkspace,
        plan: S5ApiFrameStageScratchPlan
    ): S5ApiFrameStageScratchResult {
        require(plan.historyRingIndex in 0 until workspace.ringCount) {
            "Stage input history ring index is outside the workspace."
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
            plan.sideInput(sideInputIndex).addTo(scratch)
        }

        val preActivation = scratch.copyOf()
        val activated = FloatArray(scratch.size) { index ->
            S5ApiFrameMath.nativeTanh(scratch[index])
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
