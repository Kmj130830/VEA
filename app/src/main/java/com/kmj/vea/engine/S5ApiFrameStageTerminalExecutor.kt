package com.kmj.vea.engine

/**
 * Terminal dispatch selected by FUN_180076080 from the enclosing mode field.
 *
 * Mode 1 invokes BlockMatrix vtable +0x28 (overwrite). All other mode values
 * invoke +0x30 (accumulate into the caller-initialized output frame).
 */
enum class S5ApiFrameStageTerminalDispatchMode(
    val nativeVtableSlot: S5ApiBlockMatrixVtableSlot
) {
    OVERWRITE(S5ApiBlockMatrixVtableSlot.OFFSET_28),
    ACCUMULATE(S5ApiBlockMatrixVtableSlot.OFFSET_30);

    companion object {
        fun fromNativeMode(mode: Int): S5ApiFrameStageTerminalDispatchMode =
            if (mode == 1) OVERWRITE else ACCUMULATE
    }
}

/**
 * One stage's terminal BlockMatrix operation at record +0x30.
 *
 * The native terminal factory builds a matrix with rows = final output width
 * and columns = C. FUN_180076080 passes the first C values of the activated
 * 2*C stage scratch as the input vector.
 */
interface S5ApiFrameStageTerminalOperator {
    val dispatchMode: S5ApiFrameStageTerminalDispatchMode
    val inputFeatures: Int
    val outputFeatures: Int
    val paddedOutputFeatures: Int

    /**
     * Dispatches directly into the shared frame output buffer. This matters:
     * vtable +0x28 overwrites it, while +0x30 accumulates into its current
     * contents, which were initialized by the enclosing render-frame caller.
     */
    fun applyToOutput(stageScratch: FloatArray, outputFrame: FloatArray)
}

/** BlockMatrix32 terminal operator using the native +0x28/+0x30 kernel family. */
class S5ApiFrameBlockMatrix32TerminalOperator(
    private val matrix: S5ApiBlockMatrix32,
    override val dispatchMode: S5ApiFrameStageTerminalDispatchMode,
    private val kernelContext: S5ApiBlockMatrix32KernelContext =
        S5ApiBlockMatrixPortableKernels.float32Context()
) : S5ApiFrameStageTerminalOperator {
    override val inputFeatures: Int
        get() = matrix.layout.columnCount

    override val outputFeatures: Int
        get() = matrix.layout.rowCount

    override val paddedOutputFeatures: Int
        get() = matrix.layout.lastBlockBaseRow + matrix.layout.lastBlockWidth

    override fun applyToOutput(stageScratch: FloatArray, outputFrame: FloatArray) {
        require(stageScratch.size == inputFeatures * 2) {
            "Terminal input scratch must contain exactly 2 * $inputFeatures values."
        }
        require(outputFrame.size >= paddedOutputFeatures) {
            "Terminal output frame must contain the padded extent of $paddedOutputFeatures values."
        }
        require(stageScratch.all { it.isFinite() } && outputFrame.all { it.isFinite() }) {
            "Terminal input or output contains a non-finite value."
        }
        val input = stageScratch.copyOfRange(0, inputFeatures)
        matrix.dispatch(
            input = input,
            output = outputFrame,
            slot = dispatchMode.nativeVtableSlot,
            kernelContext = kernelContext
        )
    }
}

/** BlockMatrix16 terminal operator using native 16-bit weights and float32 I/O. */
class S5ApiFrameBlockMatrix16TerminalOperator(
    private val matrix: S5ApiBlockMatrix16,
    override val dispatchMode: S5ApiFrameStageTerminalDispatchMode,
    private val kernelContext: S5ApiBlockMatrix16KernelContext =
        S5ApiBlockMatrixPortableKernels.float16Context()
) : S5ApiFrameStageTerminalOperator {
    override val inputFeatures: Int
        get() = matrix.layout.columnCount

    override val outputFeatures: Int
        get() = matrix.layout.rowCount

    override val paddedOutputFeatures: Int
        get() = matrix.layout.lastBlockBaseRow + matrix.layout.lastBlockWidth

    override fun applyToOutput(stageScratch: FloatArray, outputFrame: FloatArray) {
        require(stageScratch.size == inputFeatures * 2) {
            "Terminal input scratch must contain exactly 2 * $inputFeatures values."
        }
        require(outputFrame.size >= paddedOutputFeatures) {
            "Terminal output frame must contain the padded extent of $paddedOutputFeatures values."
        }
        require(stageScratch.all { it.isFinite() } && outputFrame.all { it.isFinite() }) {
            "Terminal input or output contains a non-finite value."
        }
        val input = stageScratch.copyOfRange(0, inputFeatures)
        matrix.dispatch(
            input = input,
            output = outputFrame,
            slot = dispatchMode.nativeVtableSlot,
            kernelContext = kernelContext
        )
    }
}

/**
 * Loads the stage terminal operator from the proven +0x30 model-tree object.
 * FUN_180060270 calls FUN_18001e360 with (rows=finalOutputVectorWidth,
 * columns=channels, matrixCount=1) for this terminal matrix.
 */
object S5ApiFrameStageTerminalOperatorLoader {
    fun load(
        stage: S5ApiFrameModelTreeIndex.StageNode,
        channels: Int,
        finalOutputVectorWidth: Int,
        nativeMode: Int,
        storagePrecision: S5ApiBlockMatrixStoragePrecision,
        float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        float16KernelContext: S5ApiBlockMatrix16KernelContext =
            S5ApiBlockMatrixPortableKernels.float16Context(),
        float32KernelContext: S5ApiBlockMatrix32KernelContext =
            S5ApiBlockMatrixPortableKernels.float32Context()
    ): S5ApiFrameStageTerminalOperator {
        require(channels > 0 && finalOutputVectorWidth > 0) {
            "Terminal matrix dimensions must be positive."
        }
        val bank = S5ApiFrameOperatorBankLoader.load(
            operatorNode = stage.terminalOperatorNode(),
            rowCount = finalOutputVectorWidth,
            columnCount = channels,
            matrixCount = 1,
            storagePrecision = storagePrecision,
            float16Encoder = float16Encoder,
            tensorDecoder = tensorDecoder
        )
        val mode = S5ApiFrameStageTerminalDispatchMode.fromNativeMode(nativeMode)
        return if (bank.isFloat16) {
            S5ApiFrameBlockMatrix16TerminalOperator(
                matrix = bank.float16Matrix(0),
                dispatchMode = mode,
                kernelContext = float16KernelContext
            )
        } else {
            S5ApiFrameBlockMatrix32TerminalOperator(
                matrix = bank.float32Matrix(0),
                dispatchMode = mode,
                kernelContext = float32KernelContext
            )
        }
    }
}

/** Copy-isolated output of the terminal stage sweep and final activation. */
class S5ApiFrameTerminalSequenceResult(
    rawOutput: FloatArray,
    activatedOutput: FloatArray,
    val dispatchMode: S5ApiFrameStageTerminalDispatchMode,
    val stageCount: Int
) {
    private val raw = rawOutput.copyOf()
    private val activated = activatedOutput.copyOf()

    init {
        require(raw.isNotEmpty() && raw.size == activated.size)
        require(raw.all { it.isFinite() } && activated.all { it.isFinite() })
        require(stageCount > 0)
    }

    val outputWidth: Int get() = raw.size

    fun copyRawOutput(): FloatArray = raw.copyOf()
    fun copyActivatedOutput(): FloatArray = activated.copyOf()
}

/**
 * Completes the S5API terminal projection stage after
 * S5ApiFrameStageSequenceExecutor has produced the ordered 2*C scratch results.
 *
 * The output buffer starts with the caller-provided frame initialization.
 * Mode 1 uses overwrite kernels; other modes use accumulating kernels. The
 * final output activation is applied only after all stage terminal operators.
 */
object S5ApiFrameTerminalSequenceExecutor {
    @Synchronized
    fun execute(
        stageSequence: S5ApiFrameStageSequenceResult,
        terminalOperators: List<S5ApiFrameStageTerminalOperator>,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialOutputFrame: FloatArray,
        preStageContribution: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false
    ): S5ApiFrameTerminalSequenceResult {
        require(terminalOperators.size == stageSequence.stageCount) {
            "Expected ${stageSequence.stageCount} terminal operators, got ${terminalOperators.size}."
        }
        require(terminalOperators.isNotEmpty())
        val dispatchMode = S5ApiFrameStageTerminalDispatchMode.fromNativeMode(nativeMode)
        val first = terminalOperators.first()
        require(first.dispatchMode == dispatchMode) {
            "Terminal operator dispatch mode does not match native mode $nativeMode."
        }
        require(initialOutputFrame.size == first.outputFeatures) {
            "Initial terminal output must contain exactly ${first.outputFeatures} logical values."
        }
        require(initialOutputFrame.all { it.isFinite() }) {
            "Initial terminal output contains a non-finite value."
        }
        require(preStageContribution == null ||
            (preStageContribution.size == first.outputFeatures &&
                preStageContribution.all { it.isFinite() })) {
            "Pre-stage contribution must contain one finite value per final output feature."
        }

        terminalOperators.forEachIndexed { index, operator ->
            require(operator.dispatchMode == dispatchMode) {
                "Terminal operator $index uses a different native dispatch mode."
            }
            require(operator.inputFeatures * 2 ==
                stageSequence.stageResult(index).scratchWidth) {
                "Terminal operator $index input width does not match its stage scratch."
            }
            require(operator.outputFeatures == first.outputFeatures &&
                operator.paddedOutputFeatures == first.paddedOutputFeatures) {
                "All stage terminal operators must share one output-vector geometry."
            }
        }

        val output = FloatArray(first.paddedOutputFeatures)
        initialOutputFrame.copyInto(output)
        for (stageIndex in terminalOperators.indices) {
            terminalOperators[stageIndex].applyToOutput(
                stageScratch = stageSequence.stageResult(stageIndex).copyActivatedScratch(),
                outputFrame = output
            )
        }

        require(output.all { it.isFinite() }) {
            "Terminal stage sweep produced a non-finite output value."
        }
        // FUN_180076080 adds the optional pre-stage projection to the terminal
        // output buffer after every terminal matrix has dispatched and before
        // its final elementwise activation.
        preStageContribution?.let { contribution ->
            for (feature in contribution.indices) output[feature] += contribution[feature]
        }
        require(output.all { it.isFinite() }) {
            "Terminal projection plus pre-stage contribution produced a non-finite value."
        }
        val raw = output.copyOf(first.outputFeatures)
        val finalActivation = S5ApiFramePostStageActivation.fromNativeStateFlags(
            finalActivationSelector = finalActivationSelector,
            capLeakyReluAtFour = capLeakyReluAtFour
        )
        val activated = finalActivation.apply(raw)
        return S5ApiFrameTerminalSequenceResult(
            rawOutput = raw,
            activatedOutput = activated,
            dispatchMode = dispatchMode,
            stageCount = terminalOperators.size
        )
    }
}
