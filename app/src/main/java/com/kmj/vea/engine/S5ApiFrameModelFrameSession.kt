package com.kmj.vea.engine

/**
 * Copy-isolated output batch from the generic S5API frame loop.
 *
 * The result contains only post-projection frames after the caller-supplied
 * output-latency window has been discarded. It is a feature-vector batch,
 * not an acoustic spectrum or PCM buffer.
 */
class S5ApiFrameModelFrameBatchResult(
    val historyPrimeFrameCount: Int,
    val outputLatencyFrameCount: Int,
    frames: List<FloatArray>
) {
    private val outputFrames = frames.map { it.copyOf() }

    init {
        require(historyPrimeFrameCount >= 0 && outputLatencyFrameCount >= 0)
        require(outputFrames.isNotEmpty()) {
            "A completed native frame batch must contain at least one output frame."
        }
        val width = outputFrames.first().size
        require(width > 0 && outputFrames.all { it.size == width && it.all(Float::isFinite) }) {
            "Native frame batch outputs must have one consistent finite feature width."
        }
    }

    val frameCount: Int get() = outputFrames.size
    val outputFeatures: Int get() = outputFrames.first().size

    fun copyFrame(frameIndex: Int): FloatArray {
        require(frameIndex in outputFrames.indices) {
            "Output frame index is outside the completed batch."
        }
        return outputFrames[frameIndex].copyOf()
    }

    fun copyFrameMajor(): FloatArray {
        val total = frameCount.toLong() * outputFeatures.toLong()
        require(total <= Int.MAX_VALUE.toLong()) {
            "Frame batch exceeds the supported FloatArray size."
        }
        val result = FloatArray(total.toInt())
        outputFrames.forEachIndexed { index, frame ->
            frame.copyInto(result, destinationOffset = index * outputFeatures)
        }
        return result
    }
}

/**
 * Prepared streaming session for the generic S5API frame graph.
 *
 * Model-owned matrices, typed tensors, parameter history, and stage operator
 * plans are decoded once when the session is created. Each processFrame()
 * call only supplies frame-local values and advances the persistent history
 * workspace. The same session should be retained across the frames of one
 * utterance and reset at utterance boundaries.
 */
class S5ApiFrameModelFrameSession private constructor(
    val modelTree: S5ApiFrameModelTreeIndex,
    val layout: S5ApiFrameHistoryWorkspaceLayout,
    val workspace: S5ApiFrameHistoryWorkspace,
    private val initialOperators: List<S5ApiFrameVectorOperator>,
    private val stagePlans: List<S5ApiFrameStageRuntimePlan>,
    private val preStageProjection: S5ApiFramePreStageProjection?,
    private val parameterHistory: S5ApiFrameParameterHistory?,
    private val preStagePrefixFeatureCount: Int?,
    private val projectionStack: S5ApiFrameProjectionStack?
) {
    @Synchronized
    fun processFrame(
        inputFrame: FloatArray,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialTerminalOutput: FloatArray,
        preStagePrefixFeatures: FloatArray? = null,
        parameterHistoryFrameIndex: Int = 0,
        parameterHistoryParam8: Float = -1f,
        parameterHistoryParam9: Float = 0f,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        initialResidual: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false,
        runPostProjectionStack: Boolean = true
    ): S5ApiFrameModelFrameResult {
        if (modelTree.preStageEnabled) {
            val prefix = requireNotNull(preStagePrefixFeatures) {
                "The model enables pre-stage projection but no caller prefix vector was supplied."
            }
            require(prefix.size == preStagePrefixFeatureCount) {
                "Pre-stage prefix width changed within the prepared frame session."
            }
        } else {
            require(preStagePrefixFeatures == null) {
                "A caller prefix was supplied although the model disables pre-stage projection."
            }
        }

        val frameResult = S5ApiFrameModelFrameExecutor.execute(
            modelTree = modelTree,
            workspace = workspace,
            layout = layout,
            inputFrame = inputFrame,
            initialOperators = initialOperators,
            stagePlans = stagePlans,
            nativeMode = nativeMode,
            finalActivationSelector = finalActivationSelector,
            initialTerminalOutput = initialTerminalOutput,
            preStageProjection = preStageProjection,
            preStagePrefixFeatures = preStagePrefixFeatures,
            parameterHistory = parameterHistory,
            parameterHistoryFrameIndex = parameterHistoryFrameIndex,
            parameterHistoryParam8 = parameterHistoryParam8,
            parameterHistoryParam9 = parameterHistoryParam9,
            sideInputRowIndicesByStage = sideInputRowIndicesByStage,
            initialResidual = initialResidual,
            capLeakyReluAtFour = capLeakyReluAtFour
        )
        val postProjectionOutput = if (runPostProjectionStack) {
            projectionStack?.forward(frameResult.terminalSequence.copyActivatedOutput())
        } else {
            null
        }
        return S5ApiFrameModelFrameResult(
            initialStageFrame = frameResult.copyInitialStageFrame(),
            stageSequence = frameResult.stageSequence,
            terminalSequence = frameResult.terminalSequence,
            postProjectionOutput = postProjectionOutput
        )
    }

    /**
     * Executes the native caller-side sequence for one frame:
     * Dense/residual/tanh pre-projection -> Gaussian pitch tail -> this
     * session's initial-history, stage, and terminal frame graph.
     *
     * The prepared input width is checked against the native initial ring.
     * This avoids silently truncating or padding a mismatched model descriptor.
     */
    @Synchronized
    fun processProjectedFrame(
        baseFrameFeatures: FloatArray,
        preProjectionChain: S5ApiFramePreProjectionChain,
        pitchDistributionWidth: Int,
        minimumFrequencyHz: Float,
        maximumFrequencyHz: Float,
        fundamentalFrequencyHz: Float,
        pitchTailScale: Float,
        appendPitchScaleSentinel: Boolean,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialTerminalOutput: FloatArray,
        preStagePrefixFeatures: FloatArray? = null,
        parameterHistoryFrameIndex: Int = 0,
        parameterHistoryParam8: Float = -1f,
        parameterHistoryParam9: Float = 0f,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        initialResidual: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false,
        runPostProjectionStack: Boolean = true
    ): S5ApiFrameModelFrameResult {
        val preparedInput = preProjectionChain.buildFrameInputWithPitchDistribution(
            input = baseFrameFeatures,
            distributionWidth = pitchDistributionWidth,
            minimumFrequencyHz = minimumFrequencyHz,
            maximumFrequencyHz = maximumFrequencyHz,
            fundamentalFrequencyHz = fundamentalFrequencyHz,
            tailScale = pitchTailScale,
            appendScaleSentinel = appendPitchScaleSentinel
        )
        require(preparedInput.size == initialInputFeatures) {
            "Native pre-projection produced " + preparedInput.size +
                " input features, but the prepared frame session expects " +
                initialInputFeatures + "."
        }
        return processFrame(
            inputFrame = preparedInput,
            nativeMode = nativeMode,
            finalActivationSelector = finalActivationSelector,
            initialTerminalOutput = initialTerminalOutput,
            preStagePrefixFeatures = preStagePrefixFeatures,
            parameterHistoryFrameIndex = parameterHistoryFrameIndex,
            parameterHistoryParam8 = parameterHistoryParam8,
            parameterHistoryParam9 = parameterHistoryParam9,
            sideInputRowIndicesByStage = sideInputRowIndicesByStage,
            initialResidual = initialResidual,
            capLeakyReluAtFour = capLeakyReluAtFour,
            runPostProjectionStack = runPostProjectionStack
        )
    }

    /**
     * Processes one frame using a pitch row precomputed by
     * S5ApiFramePitchDistributionBuilder.buildFrameMajor().
     */
    @Synchronized
    fun processProjectedFrameFromPitchMatrix(
        baseFrameFeatures: FloatArray,
        preProjectionChain: S5ApiFramePreProjectionChain,
        frameMajorPitchDistribution: FloatArray,
        pitchDistributionWidth: Int,
        pitchFrameIndex: Int,
        pitchTailScale: Float,
        appendPitchScaleSentinel: Boolean,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialTerminalOutput: FloatArray,
        preStagePrefixFeatures: FloatArray? = null,
        parameterHistoryFrameIndex: Int = 0,
        parameterHistoryParam8: Float = -1f,
        parameterHistoryParam9: Float = 0f,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        initialResidual: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false,
        runPostProjectionStack: Boolean = true
    ): S5ApiFrameModelFrameResult {
        val preparedInput = preProjectionChain.buildFrameInputWithPitchDistributionRow(
            input = baseFrameFeatures,
            frameMajorPitchDistribution = frameMajorPitchDistribution,
            distributionWidth = pitchDistributionWidth,
            frameIndex = pitchFrameIndex,
            tailScale = pitchTailScale,
            appendScaleSentinel = appendPitchScaleSentinel
        )
        require(preparedInput.size == initialInputFeatures) {
            "Native pre-projection produced " + preparedInput.size +
                " input features, but the prepared frame session expects " +
                initialInputFeatures + "."
        }
        return processFrame(
            inputFrame = preparedInput,
            nativeMode = nativeMode,
            finalActivationSelector = finalActivationSelector,
            initialTerminalOutput = initialTerminalOutput,
            preStagePrefixFeatures = preStagePrefixFeatures,
            parameterHistoryFrameIndex = parameterHistoryFrameIndex,
            parameterHistoryParam8 = parameterHistoryParam8,
            parameterHistoryParam9 = parameterHistoryParam9,
            sideInputRowIndicesByStage = sideInputRowIndicesByStage,
            initialResidual = initialResidual,
            capLeakyReluAtFour = capLeakyReluAtFour,
            runPostProjectionStack = runPostProjectionStack
        )
    }

    /**
     * Executes one native frame using the event-feature row selected by the
     * recovered phone-to-frame ownership map, then appends that frame's
     * precomputed pitch-distribution row and advances this persistent session.
     *
     * Relative event start, duration and event-control arrays remain available
     * from frameAlignment, but are not appended to the feature row: their
     * consumer fields in the caller path remain separate runtime inputs.
     */
    @Synchronized
    fun processAlignedPhoneFrame(
        alignedPhoneFeatures: S5ApiFrameAlignedPhoneFeatureMatrix,
        frameAlignment: S5ApiTimedPhoneFrameAlignment,
        frameIndex: Int,
        preProjectionChain: S5ApiFramePreProjectionChain,
        frameMajorPitchDistribution: FloatArray,
        pitchDistributionWidth: Int,
        pitchTailScale: Float,
        appendPitchScaleSentinel: Boolean,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialTerminalOutput: FloatArray,
        preStagePrefixFeatures: FloatArray? = null,
        parameterHistoryFrameIndex: Int = 0,
        parameterHistoryParam8: Float = -1f,
        parameterHistoryParam9: Float = 0f,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        initialResidual: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false,
        runPostProjectionStack: Boolean = true
    ): S5ApiFrameModelFrameResult {
        require(alignedPhoneFeatures.frameCount == frameAlignment.frameCount) {
            "Aligned phone-feature rows and native phone-frame metadata must have the same frame count."
        }
        require(pitchDistributionWidth > 0) {
            "Pitch-distribution width must be positive."
        }
        require(frameIndex in 0 until frameAlignment.frameCount) {
            "Frame index is outside the aligned phone/timing matrices."
        }
        require(frameMajorPitchDistribution.size.toLong() %
            pitchDistributionWidth.toLong() == 0L) {
            "Pitch-distribution matrix must contain complete frame rows."
        }
        val pitchFrameCount =
            frameMajorPitchDistribution.size / pitchDistributionWidth
        require(pitchFrameCount >= frameAlignment.frameCount) {
            "Pitch-distribution matrix must cover every native phone frame."
        }
        val baseFrameFeatures = alignedPhoneFeatures.frame(frameIndex)
        return processProjectedFrameFromPitchMatrix(
            baseFrameFeatures = baseFrameFeatures,
            preProjectionChain = preProjectionChain,
            frameMajorPitchDistribution = frameMajorPitchDistribution,
            pitchDistributionWidth = pitchDistributionWidth,
            pitchFrameIndex = frameIndex,
            pitchTailScale = pitchTailScale,
            appendPitchScaleSentinel = appendPitchScaleSentinel,
            nativeMode = nativeMode,
            finalActivationSelector = finalActivationSelector,
            initialTerminalOutput = initialTerminalOutput,
            preStagePrefixFeatures = preStagePrefixFeatures,
            parameterHistoryFrameIndex = parameterHistoryFrameIndex,
            parameterHistoryParam8 = parameterHistoryParam8,
            parameterHistoryParam9 = parameterHistoryParam9,
            sideInputRowIndicesByStage = sideInputRowIndicesByStage,
            initialResidual = initialResidual,
            capLeakyReluAtFour = capLeakyReluAtFour,
            runPostProjectionStack = runPostProjectionStack
        )
    }

    /**
     * Processes an aligned phone frame using the coupled F0/gate/Gaussian
     * inputs produced by [S5ApiFramePitchInputsBuilder]. The per-frame gate
     * value is forwarded as the pitch-tail scale used by the pre-projection
     * chain. F0 may contain extra ceil-generated tail rows beyond phone
     * alignment; only the phone-aligned frame range is consumed here.
     */
    @Synchronized
    fun processAlignedPhoneFrameWithPitchInputs(
        alignedPhoneFeatures: S5ApiFrameAlignedPhoneFeatureMatrix,
        frameAlignment: S5ApiTimedPhoneFrameAlignment,
        frameIndex: Int,
        preProjectionChain: S5ApiFramePreProjectionChain,
        pitchInputs: S5ApiFramePitchInputs,
        appendPitchScaleSentinel: Boolean,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialTerminalOutput: FloatArray,
        preStagePrefixFeatures: FloatArray? = null,
        parameterHistoryFrameIndex: Int = 0,
        parameterHistoryParam8: Float = -1f,
        parameterHistoryParam9: Float = 0f,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        initialResidual: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false,
        runPostProjectionStack: Boolean = true
    ): S5ApiFrameModelFrameResult {
        require(pitchInputs.frameCount >= frameAlignment.frameCount) {
            "Coupled pitch inputs must cover every phone-aligned frame."
        }
        return processAlignedPhoneFrame(
            alignedPhoneFeatures = alignedPhoneFeatures,
            frameAlignment = frameAlignment,
            frameIndex = frameIndex,
            preProjectionChain = preProjectionChain,
            frameMajorPitchDistribution = pitchInputs.gaussianDistributionByFrame,
            pitchDistributionWidth = pitchInputs.distributionWidth,
            pitchTailScale = pitchInputs.pitchTailScaleAt(frameIndex),
            appendPitchScaleSentinel = appendPitchScaleSentinel,
            nativeMode = nativeMode,
            finalActivationSelector = finalActivationSelector,
            initialTerminalOutput = initialTerminalOutput,
            preStagePrefixFeatures = preStagePrefixFeatures,
            parameterHistoryFrameIndex = parameterHistoryFrameIndex,
            parameterHistoryParam8 = parameterHistoryParam8,
            parameterHistoryParam9 = parameterHistoryParam9,
            sideInputRowIndicesByStage = sideInputRowIndicesByStage,
            initialResidual = initialResidual,
            capLeakyReluAtFour = capLeakyReluAtFour,
            runPostProjectionStack = runPostProjectionStack
        )
    }

    /**
     * Runs the native FUN_18003ab70 frame-loop policy over an already-prepared
     * [frame][feature] input matrix.
     *
     * Native order:
     * 1. Repeat the first input frame for the state-reported history-prime count,
     *    executing FUN_180076080 without the FUN_180077520 output projection.
     * 2. Execute outputLatencyFrameCount + frameCount input ticks.
     * 3. Clamp input selection to the last available frame during the trailing
     *    latency flush, run both frame functions, and retain only ticks after
     *    the output latency.
     *
     * Both counts are explicit because the native values come from render-state
     * fields (FUN_180028cf0 and the selected +0xE0 latency entry). They are
     * never guessed from the phone matrix or FFT geometry. The input matrix
     * must already match this session's initial-ring feature width; this method
     * does not build the VTB2/VTMG model input or infer a pitch track.
     */
    /**
     * Prepares the native timed-phone input:
     * event-owned phone row + four timing/control scalars, then executes the
     * recovered FUN_18003ab70 history-prime, latency-flush and output loop.
     *
     * This entry point is separate from processProjectedFrame*(), whose
     * FUN_18003e920 path applies two Dense/residual/tanh projections and a
     * Gaussian pitch tail instead of this four-value suffix.
     */
    @Synchronized
    fun processAlignedPhoneFrameBatchWithNativeTimingControls(
        eventFeatures: S5ApiDefaultPhoneFeatureMatrix,
        frameAlignment: S5ApiTimedPhoneFrameAlignment,
        historyPrimeFrameCount: Int,
        outputLatencyFrameCount: Int,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialTerminalOutput: FloatArray,
        preStagePrefixFeatures: FloatArray? = null,
        parameterHistoryFrameIndex: Int = 0,
        parameterHistoryParam8: Float = -1f,
        parameterHistoryParam9: Float = 0f,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        initialResidual: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false
    ): S5ApiFrameModelFrameBatchResult {
        val preparedFrameInputs =
            S5ApiFrameAlignedPhoneFeatureMatrixBuilder.buildWithNativeTimingControlSuffix(
                eventFeatures = eventFeatures,
                frameAlignment = frameAlignment
            )
        return processAlignedFrameBatch(
            preparedFrameInputs = preparedFrameInputs,
            historyPrimeFrameCount = historyPrimeFrameCount,
            outputLatencyFrameCount = outputLatencyFrameCount,
            nativeMode = nativeMode,
            finalActivationSelector = finalActivationSelector,
            initialTerminalOutput = initialTerminalOutput,
            preStagePrefixFeatures = preStagePrefixFeatures,
            parameterHistoryFrameIndex = parameterHistoryFrameIndex,
            parameterHistoryParam8 = parameterHistoryParam8,
            parameterHistoryParam9 = parameterHistoryParam9,
            sideInputRowIndicesByStage = sideInputRowIndicesByStage,
            initialResidual = initialResidual,
            capLeakyReluAtFour = capLeakyReluAtFour
        )
    }

    @Synchronized
    fun processAlignedFrameBatch(
        preparedFrameInputs: S5ApiFrameAlignedPhoneFeatureMatrix,
        historyPrimeFrameCount: Int,
        outputLatencyFrameCount: Int,
        nativeMode: Int,
        finalActivationSelector: Int,
        initialTerminalOutput: FloatArray,
        preStagePrefixFeatures: FloatArray? = null,
        parameterHistoryFrameIndex: Int = 0,
        parameterHistoryParam8: Float = -1f,
        parameterHistoryParam9: Float = 0f,
        sideInputRowIndicesByStage: List<IntArray> = emptyList(),
        initialResidual: FloatArray? = null,
        capLeakyReluAtFour: Boolean = false
    ): S5ApiFrameModelFrameBatchResult {
        require(preparedFrameInputs.frameCount > 0) {
            "Native frame batching requires at least one prepared input frame."
        }
        require(preparedFrameInputs.featureWidth == initialInputFeatures) {
            "Prepared frame input width ${preparedFrameInputs.featureWidth} does not match " +
                "the native initial ring width $initialInputFeatures."
        }
        require(historyPrimeFrameCount >= 0 && outputLatencyFrameCount >= 0) {
            "Native history-prime and output-latency counts must be non-negative."
        }
        val totalTicks = outputLatencyFrameCount.toLong() +
            preparedFrameInputs.frameCount.toLong()
        require(totalTicks in 1..Int.MAX_VALUE.toLong()) {
            "Native frame batch tick count exceeds the supported Int range."
        }
        check(projectionStack != null) {
            "The native frame loop requires the FUN_180077520 projection stack before it can emit output frames."
        }
        require(initialTerminalOutput.size == modelTree.finalOutputVectorWidth) {
            "Initial terminal output must match the native frame graph's final output width."
        }

        val firstInput = preparedFrameInputs.frame(0)
        repeat(historyPrimeFrameCount) {
            processFrame(
                inputFrame = firstInput,
                nativeMode = nativeMode,
                finalActivationSelector = finalActivationSelector,
                initialTerminalOutput = initialTerminalOutput.copyOf(),
                preStagePrefixFeatures = preStagePrefixFeatures,
                parameterHistoryFrameIndex = parameterHistoryFrameIndex,
                parameterHistoryParam8 = parameterHistoryParam8,
                parameterHistoryParam9 = parameterHistoryParam9,
                sideInputRowIndicesByStage = sideInputRowIndicesByStage,
                initialResidual = initialResidual,
                capLeakyReluAtFour = capLeakyReluAtFour,
                runPostProjectionStack = false
            )
        }

        val outputFrames = ArrayList<FloatArray>(preparedFrameInputs.frameCount)
        for (tick in 0 until totalTicks.toInt()) {
            val sourceFrameIndex = minOf(tick, preparedFrameInputs.frameCount - 1)
            val result = processFrame(
                inputFrame = preparedFrameInputs.frame(sourceFrameIndex),
                nativeMode = nativeMode,
                finalActivationSelector = finalActivationSelector,
                initialTerminalOutput = initialTerminalOutput.copyOf(),
                preStagePrefixFeatures = preStagePrefixFeatures,
                parameterHistoryFrameIndex = parameterHistoryFrameIndex,
                parameterHistoryParam8 = parameterHistoryParam8,
                parameterHistoryParam9 = parameterHistoryParam9,
                sideInputRowIndicesByStage = sideInputRowIndicesByStage,
                initialResidual = initialResidual,
                capLeakyReluAtFour = capLeakyReluAtFour,
                runPostProjectionStack = true
            )
            if (tick >= outputLatencyFrameCount) {
                outputFrames += requireNotNull(result.copyPostProjectionOutput()) {
                    "FUN_180077520 did not produce the required output frame."
                }
            }
        }

        check(outputFrames.size == preparedFrameInputs.frameCount) {
            "Native frame batch produced ${outputFrames.size} outputs; expected ${preparedFrameInputs.frameCount}."
        }
        return S5ApiFrameModelFrameBatchResult(
            historyPrimeFrameCount = historyPrimeFrameCount,
            outputLatencyFrameCount = outputLatencyFrameCount,
            frames = outputFrames
        )
    }


    /** Clears all circular history at the start of a new utterance. */
    @Synchronized
    fun resetHistory() = workspace.reset()

    /** Immutable description of the prepared model-owned input dimensions. */
    val initialInputFeatures: Int
        get() = layout.ringSpecs[0].elementCount

    val stageCount: Int
        get() = stagePlans.size

    companion object {
        /**
         * Decodes root model data once and prepares the persistent frame
         * session. Stage-specific runtime dimensions remain explicit in
         * layout and stagePlans; they are not inferred from tensor length.
         */
        fun create(
            modelTree: S5ApiFrameModelTreeIndex,
            layout: S5ApiFrameHistoryWorkspaceLayout,
            stagePlans: List<S5ApiFrameStageRuntimePlan>,
            storagePrecision: S5ApiBlockMatrixStoragePrecision,
            preStagePrefixFeatureCount: Int? = null,
            float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null,
            tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
            float16KernelContext: S5ApiBlockMatrix16KernelContext =
                S5ApiBlockMatrixPortableKernels.float16Context(),
            float32KernelContext: S5ApiBlockMatrix32KernelContext =
                S5ApiBlockMatrixPortableKernels.float32Context(),
            projectionStack: S5ApiFrameProjectionStack? = null,
            preparedInitialOperators: List<S5ApiFrameVectorOperator>? = null
        ): S5ApiFrameModelFrameSession {
            require(layout.stageCount > 0) {
                "A streaming S5API frame session requires at least one nested stage."
            }
            require(modelTree.stages.size == layout.stageCount) {
                "Model tree stage count does not match the native frame-state layout."
            }
            require(stagePlans.size == layout.stageCount) {
                "Expected " + layout.stageCount + " stage plans, got " + stagePlans.size + "."
            }
            require(projectionStack == null ||
                projectionStack.inputFeatures == modelTree.finalOutputVectorWidth) {
                "FUN_180077520 projection input width must match FUN_180076080 final output width."
            }
            stagePlans.forEachIndexed { index, plan ->
                require(plan.stageIndex == index) {
                    "Stage plans must follow model-tree order; expected $index, got ${plan.stageIndex}."
                }
                require(plan.terminalOperator.outputFeatures == modelTree.finalOutputVectorWidth) {
                    "Stage terminal output width does not match the model tree."
                }
            }

            val initialOperators = preparedInitialOperators?.toList()
                ?: S5ApiFrameInitialOperatorBankLoader.load(
                    modelTree = modelTree,
                    inputFeatures = layout.ringSpecs[0].elementCount,
                    outputFeatures = layout.ringSpecs[1].elementCount,
                    initialOperatorCount = layout.initialOperatorCount,
                    storagePrecision = storagePrecision,
                    float16Encoder = float16Encoder,
                    tensorDecoder = tensorDecoder,
                    float16KernelContext = float16KernelContext,
                    float32KernelContext = float32KernelContext
                )
            require(initialOperators.size == layout.initialOperatorCount) {
                "Prepared initial-operator count does not match the native frame-state layout."
            }
            initialOperators.forEachIndexed { index, operator ->
                require(operator.inputFeatures == layout.ringSpecs[0].elementCount) {
                    "Prepared initial operator $index input width does not match the native input ring."
                }
                require(operator.outputFeatures == layout.ringSpecs[1].elementCount) {
                    "Prepared initial operator $index output width does not match the first stage ring."
                }
            }
            val parameterHistory = S5ApiFrameParameterHistoryLoader.loadOrNull(
                modelTree = modelTree,
                tensorDecoder = tensorDecoder
            )
            val preStageProjection = if (modelTree.preStageEnabled) {
                val prefixWidth = requireNotNull(preStagePrefixFeatureCount) {
                    "The model enables pre-stage projection but no prefix feature width was supplied."
                }
                require(prefixWidth >= 0) {
                    "Pre-stage prefix feature width cannot be negative."
                }
                S5ApiFramePreStageProjectionLoader.loadForFrame(
                    modelTree = modelTree,
                    prefixFeatureCount = prefixWidth,
                    parameterHistory = parameterHistory,
                    storagePrecision = storagePrecision,
                    float16Encoder = float16Encoder,
                    tensorDecoder = tensorDecoder,
                    float16KernelContext = float16KernelContext,
                    float32KernelContext = float32KernelContext
                ) ?: throw IllegalStateException(
                    "The model enables pre-stage projection but its model-backed loader returned null."
                )
            } else {
                require(preStagePrefixFeatureCount == null) {
                    "A pre-stage prefix width was supplied although the model disables pre-stage projection."
                }
                null
            }

            return S5ApiFrameModelFrameSession(
                modelTree = modelTree,
                layout = layout,
                workspace = layout.createWorkspace(),
                initialOperators = initialOperators,
                stagePlans = stagePlans.toList(),
                preStageProjection = preStageProjection,
                parameterHistory = parameterHistory,
                preStagePrefixFeatureCount = preStagePrefixFeatureCount,
                projectionStack = projectionStack
            )
        }
    }
}
