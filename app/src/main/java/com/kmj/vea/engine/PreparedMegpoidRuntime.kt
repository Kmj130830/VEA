package com.kmj.vea.engine

/**
 * Fully checked, reusable model-side state prepared for an AI Megpoid render.
 *
 * The feature tensor passed into S5MegpoidSequenceTransitionPipeline and the
 * final spectral-to-PCM path are deliberately separate: this object is not
 * itself a completed singing renderer.
 */
/**
 * Checked input for the model-backed pre-residual Dense stage.
 * Phone rows are transposed from [position][feature] to [feature][position].
 */
data class PreparedMegpoidPhoneInput(
    val matrix: S5ApiDefaultPhoneFeatureMatrix,
    val denseDimensions: S5MegpoidDenseProjectionDimensions,
    val denseNormalizationStage: S5MegpoidDenseNormalizationStage
) {
    fun runDense(
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel
    ): FloatArray {
        require(matrix.rowCount > 0) { "The phone feature matrix is empty." }
        return denseNormalizationStage.forward(
            input = matrix.toFeatureMajor(),
            positions = matrix.rowCount,
            gemm = gemm,
            statistics = statistics
        )
    }
}

/**
 * Timed note-to-phone alignment together with the ready-to-run pre-residual
 * Dense input. Fallback labels remain visible so unsupported phone symbols
 * can be corrected instead of silently accepted as valid model categories.
 */
data class PreparedMegpoidExplicitPhoneInput(
    val alignment: VsmNotePhoneAlignmentResult,
    val input: PreparedMegpoidPhoneInput
)

/** One track's explicit-phone result after the loaded Megpoid sequence graph. */
data class PreparedMegpoidTrackSequenceOutput(
    val trackId: String,
    val result: PreparedMegpoidExplicitPhoneSequenceResult
)

data class PreparedMegpoidRuntime(
    val modelPackage: S5VoicebankModelPackage,
    val namedLayerParameters: List<S5MegpoidPackedNamedLayer>,
    val residualBlocks: List<S5MegpoidCompiledRuntimeBlock>,
    val runtimeOptions: S5MegpoidRuntimeOptionsDescriptor,
    val inputSchedules: List<VsmRenderSchedule>
) : AutoCloseable {
    private val nativeParameterLock = Any()
    private var nativeParameterSet: S5MegpoidNativeParameterSet? = null
    private var closed = false

    /**
     * Lazily creates the native 9-layer descriptor table for the future VTMG
     * forward path. The caller must not retain/use this handle after close().
     * Sequence-only callers do not allocate the native table.
     */
    val nativeNamedLayerParameterSet: S5MegpoidNativeParameterSet
        get() = synchronized(nativeParameterLock) {
            check(!closed) { "Prepared Megpoid runtime is closed." }
            nativeParameterSet ?: modelPackage.prepareNativeNamedLayerParameterSet()
                .also { nativeParameterSet = it }
        }

    /** Releases native tensor storage if the forward-path descriptor table was requested. */
    override fun close() {
        synchronized(nativeParameterLock) {
            if (closed) return
            closed = true
            nativeParameterSet?.close()
            nativeParameterSet = null
        }
    }

    internal fun requireOpenForOperatorBundle() {
        synchronized(nativeParameterLock) {
            check(!closed) { "Prepared Megpoid runtime is closed." }
        }
    }

    /**
     * Output-transform inputs populated from the same selected VTB2
     * runtime-options object and the verified S5API blank-root defaults.
     * This prepares the final inverse/overlap stage; it does not generate
     * the model's complex spectrum or render PCM by itself.
     */
    val outputTransformInputs: S5MegpoidOutputTransformInputs
        get() = runtimeOptions.buildOutputTransformInputsFromNativeMegpoidDefaults()

    /** Decoded Alternate tensor parameters available in AI Megpoid V7's selected VTB2 subtree. */
    fun prepareAlternateTransitionParameters(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): List<S5MegpoidPreparedAlternateTransition> =
        modelPackage.prepareAlternateTransitionParameters(tensorDecoder)

    /** Builds one reverse-transition operator from the exact model tensors. */
    fun prepareAlternateTemporalProjection(
        sequenceIndex: Int,
        channels: Int = 32,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidAlternateTemporalProjection =
        modelPackage.prepareAlternateTemporalProjection(
            sequenceIndex = sequenceIndex,
            channels = channels,
            tensorDecoder = tensorDecoder
        )

    /**
     * Prepares the separate shared VTMG base-graph projection plan.
     *
     * This is not automatically inserted into the active VTB2
     * Dense/Temporal/Alternate/Residual sequence pipeline because the
     * renderer descriptor-to-VTMG-stage binding is not yet established.
     */
    fun prepareSharedVtmgProjectionPlan(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        convertBanked: (FloatArray, Int, Int, Int, Int) -> FloatArray =
            NativeS5TensorBridge::convertVtmgBankWeightsForV0Naive
    ): S5VtmgMegpoidGraphPlan = modelPackage.prepareSharedVtmgProjectionPlan(
        tensorDecoder = tensorDecoder,
        convertBanked = convertBanked
    )

    /**
     * Eagerly prepares every operator-parameter domain currently identified
     * in the supplied AI Megpoid V7 package:
     *
     * - VTB2 Dense/Temporal/Alternate/Residual sequence operators and 8 blocks;
     * - the selected 32-to-multipart output head and optional carrier fusion;
     * - all nine shared VTMG named-layer projections and their native descriptor table;
     * - the separate model-selected 9-stage generic S5API frame graph.
     *
     * The frame graph and VTMG plans are intentionally retained as separate
     * components. Their descriptor bindings to the VTB2 sequence output have
     * not been established, so this method does not fabricate a unified
     * forward schedule or claim audio/WAV readiness.
     */
    fun prepareAllKnownModelOperators(
        options: S5MegpoidOperatorPreparationOptions,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        firstInputWorkspace: S5MegpoidWorkspaceSlot = S5MegpoidWorkspaceSlot.FIRST,
        convertVtmgBanked: (FloatArray, Int, Int, Int, Int) -> FloatArray =
            NativeS5TensorBridge::convertVtmgBankWeightsForV0Naive
    ): S5MegpoidModelOperatorPreparation {
        requireOpenForOperatorBundle()
        check(runtimeOptions.alternateTransitionEnabled) {
            "This preparation path requires the model-selected Alternate transition graph."
        }
        check(runtimeOptions.usesMultiPartOutputHead) {
            "This preparation path requires the model-selected multipart output head."
        }
        require(residualBlocks.size == 8) {
            "AI Megpoid V7 operator preparation requires all eight compiled residual blocks."
        }

        // Build the active VTB2 sequence graph from model-owned parameters.
        val sequencePipeline = createMegpoidV7AlternateSequenceTransitionPipeline(
            tensorDecoder = tensorDecoder,
            firstInputWorkspace = firstInputWorkspace
        )
        val activeOutputStage = prepareActiveMultipartProjectionStage(tensorDecoder)
        require(activeOutputStage.inputFeatures == 32 &&
            activeOutputStage.outputFeatures == runtimeOptions.postResidualHeadFeatureWidth) {
            "The active output projection does not match the selected VTB2 multipart geometry."
        }

        // Carrier is an optional native branch. A disabled branch is reported
        // as not enabled rather than counted as missing operator preparation.
        val carrierParameters = if (runtimeOptions.carrierFusionEnabled) {
            prepareCarrierFusionActiveParameters(tensorDecoder)
        } else {
            null
        }

        // Decode and validate the nine shared named VTMG layers as independent
        // reusable projections; do not guess their active renderer stage slots.
        val sharedVtmgPlan = prepareSharedVtmgProjectionPlan(
            tensorDecoder = tensorDecoder,
            convertBanked = convertVtmgBanked
        )
        require(sharedVtmgPlan.layerNames.size == 9) {
            "The shared VTMG graph must contain all nine named layers."
        }

        // The mode-selected generic frame graph has its own caller controls.
        val genericFrameSession = modelPackage.createNativeFrameModelSessionWithProjection(
            nativeTerminalMode = options.nativeTerminalMode,
            hiddenActivation = options.frameHiddenActivation,
            clampLeakyReluToFour = options.clampLeakyReluToFour,
            finalTanhEnabled = options.finalTanhEnabled,
            branchIndex = options.frameProjectionBranchIndex,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
            tensorDecoder = tensorDecoder
        )
        require(genericFrameSession.stageCount == 9) {
            "The selected AI Megpoid generic frame graph must contain nine stages."
        }

        // Allocate the persistent native descriptor-pair table last. Its
        // ownership remains with this PreparedMegpoidRuntime and is released
        // by close().
        val nativeParameterSet = nativeNamedLayerParameterSet

        val groups = listOf(
            S5MegpoidOperatorPreparationGroup(
                S5MegpoidOperatorPreparationDomain.VTB2_SEQUENCE_TRANSITIONS,
                S5MegpoidOperatorPreparationState.PREPARED,
                1,
                "Dense + normalization + Temporal + Alternate sequence pipeline"
            ),
            S5MegpoidOperatorPreparationGroup(
                S5MegpoidOperatorPreparationDomain.VTB2_RESIDUAL_BLOCKS,
                S5MegpoidOperatorPreparationState.PREPARED,
                residualBlocks.size,
                "All eight VTB2 residual block parameter records compiled"
            ),
            S5MegpoidOperatorPreparationGroup(
                S5MegpoidOperatorPreparationDomain.VTB2_MULTIPART_OUTPUT_HEAD,
                S5MegpoidOperatorPreparationState.PREPARED,
                1,
                "Active 32-to-${activeOutputStage.outputFeatures} output projection"
            ),
            S5MegpoidOperatorPreparationGroup(
                S5MegpoidOperatorPreparationDomain.VTB2_CARRIER_FUSION,
                if (carrierParameters != null) {
                    S5MegpoidOperatorPreparationState.PREPARED
                } else {
                    S5MegpoidOperatorPreparationState.NOT_ENABLED
                },
                if (carrierParameters != null) 1 else 0,
                if (carrierParameters != null) {
                    "Active carrier Dense/fusion parameters prepared"
                } else {
                    "Carrier fusion is disabled by this model's runtime options"
                }
            ),
            S5MegpoidOperatorPreparationGroup(
                S5MegpoidOperatorPreparationDomain.VTMG_NAMED_LAYER_PROJECTIONS,
                S5MegpoidOperatorPreparationState.PREPARED,
                sharedVtmgPlan.layerNames.size,
                "All nine named VTMG layers decoded into operator-ready projection plans"
            ),
            S5MegpoidOperatorPreparationGroup(
                S5MegpoidOperatorPreparationDomain.VTMG_NATIVE_DESCRIPTOR_TABLE,
                S5MegpoidOperatorPreparationState.PREPARED,
                9,
                "Nine native weight/bias descriptor pairs allocated and retained by the runtime"
            ),
            S5MegpoidOperatorPreparationGroup(
                S5MegpoidOperatorPreparationDomain.VTB2_GENERIC_FRAME_GRAPH,
                S5MegpoidOperatorPreparationState.PREPARED,
                genericFrameSession.stageCount,
                "Model-selected initial bank, nine stages, terminal banks and projection stack prepared"
            )
        )
        val report = S5MegpoidOperatorPreparationReport(
            groups = groups,
            unresolvedBindings = listOf(
                "The nine VTMG layer tensors are not yet mapped to active renderer stage descriptors.",
                "The separate 9-stage generic frame graph is not yet proven to consume the VTB2 sequence output.",
                "The generic frame graph's caller prefix, pitch-grid controls and frame-local state still require live render-state inputs.",
                "The final 128-wide generic frame feature vector is not yet verified as the VTB2 acoustic spectrum input.",
                "Full inverse-FFT/overlap-add PCM parity and a complete singing WAV remain unverified."
            )
        )
        check(report.allKnownOperatorParametersPrepared)
        return S5MegpoidModelOperatorPreparation(
            ownerRuntime = this,
            nativeParameterSet = nativeParameterSet,
            sequencePipeline = sequencePipeline,
            activeMultipartOutputStage = activeOutputStage,
            carrierFusionActiveParameters = carrierParameters,
            sharedVtmgGraphPlan = sharedVtmgPlan,
            genericFrameSession = genericFrameSession,
            report = report
        )
    }

    /**
     * Creates the complete model-backed AI Megpoid V7 Alternate sequence
     * pipeline using this runtime's already compiled residual blocks.
     *
     * The default native decoder reuses the model parameter arrays prepared by
     * prepareMegpoidRuntime(), avoiding a second decode/compile pass, but creates
     * fresh block instances so every pipeline has independent mutable history.
     * A caller-supplied decoder rebuilds the residual blocks with that decoder.
     *
     * The returned pipeline owns utterance-local residual history; keep one
     * instance for sequential processing and call resetHistory() at the
     * beginning of a new utterance.
     */
    fun createMegpoidV7AlternateSequenceTransitionPipeline(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        firstInputWorkspace: S5MegpoidWorkspaceSlot = S5MegpoidWorkspaceSlot.FIRST
    ): S5MegpoidAlternateSequenceTransitionPipeline {
        val sessionResidualBlocks = if (tensorDecoder === NativeS5TypedTensorDecoder) {
            // Keep the decoded model tensors shared, but never share the mutable
            // per-block depthwise history between independently created pipelines.
            residualBlocks.map(S5MegpoidCompiledRuntimeBlock::newSessionCopy)
        } else {
            modelPackage.prepareRuntimeBlocks(tensorDecoder)
        }
        return modelPackage.createMegpoidV7AlternateSequenceTransitionPipeline(
            tensorDecoder = tensorDecoder,
            firstInputWorkspace = firstInputWorkspace,
            compiledResidualBlocks = sessionResidualBlocks
        )
    }

    /** Model-output spectrum dimensions recovered from root fields +0x04 and +0x08. */
    val spectrumOutputShape: S5MegpoidSpectrumOutputShape
        get() = runtimeOptions.buildSpectrumOutputShape()

    /** Allocates a zeroed complex spectrum frame for the future neural forward pass. */
    fun newModelSpectrumFrame(): FloatArray = spectrumOutputShape.newInterleavedFrame()

    /**
     * Creates the excitation source with the native AI Megpoid transform
     * constants decoded from this runtime's VTB2 options.
     */
    internal fun createNativeMegpoidExcitationGenerator(
        randomSeed: Int = S5MegpoidNativeMersenneTwister.DEFAULT_SEED
    ): S5MegpoidExcitationGenerator {
        val config = runtimeOptions.buildNativeMegpoidExcitationConfiguration()
        return S5MegpoidExcitationGenerator.withRecoveredRandomSource(
            phaseScale = config.phaseScale,
            periodScale = config.periodScale,
            sineDenominatorThreshold = config.sineDenominatorThreshold,
            wrapPhase = config.wrapPhase,
            randomSeed = randomSeed
        )
    }

    internal fun createExcitationGenerator(
        phaseScale: Float,
        periodScale: Float,
        sineDenominatorThreshold: Float,
        wrapPhase: Boolean,
        randomSeed: Int = S5MegpoidNativeMersenneTwister.DEFAULT_SEED,
        randomizeInitialPhase: Boolean = false
    ): S5MegpoidExcitationGenerator =
        S5MegpoidExcitationGenerator.withRecoveredRandomSource(
            phaseScale = phaseScale,
            periodScale = periodScale,
            sineDenominatorThreshold = sineDenominatorThreshold,
            wrapPhase = wrapPhase,
            randomSeed = randomSeed,
            randomizeInitialPhase = randomizeInitialPhase
        )

    /**
     * Creates an utterance-local excitation -> history/window -> forward FFT
     * session. Hop size and frame window stay explicit because the native
     * excitation transform's exact frame-hop mapping still needs differential
     * confirmation; do not infer it automatically from outputSamples=320.
     */
    fun createForwardExcitationSession(
        phaseScale: Float,
        periodScale: Float,
        sineDenominatorThreshold: Float,
        wrapPhase: Boolean,
        hopSamples: Int,
        frameWindow: FloatArray,
        initialHistory: FloatArray = FloatArray(spectrumOutputShape.fftSize),
        randomSeed: Int = S5MegpoidNativeMersenneTwister.DEFAULT_SEED,
        randomizeInitialPhase: Boolean = false
    ): S5MegpoidForwardExcitationSession =
        S5MegpoidForwardExcitationSession(
            excitationGenerator = createExcitationGenerator(
                phaseScale = phaseScale,
                periodScale = periodScale,
                sineDenominatorThreshold = sineDenominatorThreshold,
                wrapPhase = wrapPhase,
                randomSeed = randomSeed,
                randomizeInitialPhase = randomizeInitialPhase
            ),
            fftSize = spectrumOutputShape.fftSize,
            hopSamples = hopSamples,
            frameWindow = frameWindow,
            initialHistory = initialHistory
        )

    /**
     * Creates a normal AI Megpoid forward excitation session.
     *
     * The sample hop comes from native root +0x0C (VTB2 param[3]); the
     * FFT/window length comes from root +0x04 (param[1]); and the frame
     * coefficients use the verified full-length Hann constructor defaults.
     * Native initial history is zero-filled by the resource constructor.
     */
    fun createNativeMegpoidForwardExcitationSession(
        randomSeed: Int = S5MegpoidNativeMersenneTwister.DEFAULT_SEED
    ): S5MegpoidForwardExcitationSession =
        S5MegpoidForwardExcitationSession(
            excitationGenerator = createNativeMegpoidExcitationGenerator(randomSeed),
            fftSize = spectrumOutputShape.fftSize,
            hopSamples = runtimeOptions.param3,
            frameWindow = runtimeOptions.buildNativeMegpoidExcitationFrameWindow(),
            nativeHistoryAlignment = true,
            framePitchBounds = modelPackage.framePitchBounds,
            nativeFftGateState = modelPackage.nativeFftGateState
        )

    /**
     * Creates the per-frame pitch-control bridge for the normal AI Megpoid path.
     *
     * Sample count and sample rate come from native root words +0x03/+0x04
     * (VTB2 param[3]/param[4]). The delay at root word +0x180 remains explicit
     * because it belongs to the active render state, not the VTB2 options tree.
     */
    fun createNativeMegpoidPitchControlSession(
        historyDelayFrames: Int,
        initialRawPhaseRadians: Float = 0f,
        initialPreviousFrequencyHz: Float = 0f,
        randomSeed: Int = S5MegpoidNativeMersenneTwister.DEFAULT_SEED
    ): S5MegpoidNativePitchControlSession {
        require(runtimeOptions.param3 > 0) {
            "Megpoid param[3] must be positive for raw phase-track generation."
        }
        require(runtimeOptions.param4 > 0) {
            "Megpoid param[4] must be positive for raw phase-track generation."
        }
        return S5MegpoidNativePitchControlSession(
            excitationSession = createNativeMegpoidForwardExcitationSession(randomSeed),
            phaseTrackAccumulator = S5MegpoidPhaseTrackAccumulator(
                frameSamples = runtimeOptions.param3,
                sampleRateHz = runtimeOptions.param4,
                initialPhaseRadians = initialRawPhaseRadians,
                initialPreviousFrequencyHz = initialPreviousFrequencyHz
            ),
            thetaHistory = S5MegpoidThetaCenterHistoryBuffer(historyDelayFrames),
            pitchBounds = modelPackage.framePitchBounds
        )
    }

    /**
     * Creates the frame-aligned native pitch -> raw phase -> optional
     * per-state phase-transform session using this voicebank's runtime data.
     *
     * The supplied phase configuration represents render-state constructor
     * arguments, not a guessed VTB2 object. Its hop, FFT length and frequency
     * geometry are checked against the selected model before any state is
     * allocated. The render-root theta delay remains explicit.
     */
    /**
     * Creates the recovered positive-direction forward real FFT path for the
     * supplied Megpoid model size. The 1024-point path includes F170, the
     * FUN_180081080/FUN_1800800C0 staged core, and the 1024 B930 reorder.
     *
     * Numeric parity against the vendor FFT executor remains under validation;
     * callers must opt into this adapter explicitly.
     */
    fun createNativeMegpoidForwardRealFftKernel(): S5MegpoidForwardRealFftKernel {
        val fftSize = spectrumOutputShape.fftSize
        require(fftSize == 4 || fftSize == 8 || fftSize == 16 ||
            fftSize == 32 || fftSize == 1024) {
            "No composed native forward FFT kernel is registered for size $fftSize."
        }
        return S5MegpoidNativeForwardRealFftAdapter(
            fftSize = fftSize,
            plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(fftSize),
            complexKernel = S5MegpoidNativeFftComplexDirectionKernelSelector
        )
    }

    /**
     * Creates the opt-in native inverse real-FFT adapter for the loaded
     * Megpoid spectrum size. Its returned samples retain native scaling;
     * the default output path continues to use the normalized reference.
     */
    fun createNativeMegpoidInverseRealFftKernel(): S5MegpoidInverseRealFftKernel {
        val fftSize = spectrumOutputShape.fftSize
        require(fftSize == 4 || fftSize == 8 || fftSize == 16 ||
            fftSize == 32 || fftSize == 1024) {
            "No composed native inverse FFT kernel is registered for size $fftSize."
        }
        return S5MegpoidNativeInverseRealFftAdapter(
            fftSize = fftSize,
            plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(fftSize),
            complexKernel = S5MegpoidNativeFftComplexDirectionKernelSelector
        )
    }

    fun createNativeMegpoidPitchPhasePipelineSession(
        historyDelayFrames: Int,
        phaseTransformConfiguration: S5MegpoidNativePhaseTransformStateConfiguration,
        initialRawPhaseRadians: Float = 0f,
        initialPreviousFrequencyHz: Float = 0f,
        randomSeed: Int = S5MegpoidNativeMersenneTwister.DEFAULT_SEED,
        forwardFftKernel: S5MegpoidForwardRealFftKernel =
            S5MegpoidForwardRealFft(phaseTransformConfiguration.fftSize)
    ): S5MegpoidNativePitchPhasePipelineSession {
        require(phaseTransformConfiguration.frameSampleCount == runtimeOptions.param3) {
            "Phase-transform frame hop does not match the selected VTB2 param[3]."
        }
        require(phaseTransformConfiguration.fftSize == spectrumOutputShape.fftSize) {
            "Phase-transform FFT size does not match the selected Megpoid spectrum geometry."
        }
        require(phaseTransformConfiguration.frequencyGeometryScalar == runtimeOptions.param4) {
            "Phase-transform frequency geometry does not match the selected VTB2 param[4]."
        }

        val pitchControl = createNativeMegpoidPitchControlSession(
            historyDelayFrames = historyDelayFrames,
            initialRawPhaseRadians = initialRawPhaseRadians,
            initialPreviousFrequencyHz = initialPreviousFrequencyHz,
            randomSeed = randomSeed
        )
        require(forwardFftKernel.fftSize == phaseTransformConfiguration.fftSize) {
            "Injected forward FFT size must match the native phase-transform configuration."
        }
        val phaseTransform = S5MegpoidNativePerStatePhaseTransformSession(
            configuration = phaseTransformConfiguration,
            forwardFft = forwardFftKernel
        )
        return S5MegpoidNativePitchPhasePipelineSession(
            pitchControlSession = pitchControl,
            phaseTransformSession = phaseTransform,
            nativePhaseActivationFlags =
                runtimeOptions.buildNativePhaseTrackActivationFlags()
        )
    }

    /**
     * Creates the separate FUN_18012b4a0 carrier/noise spectrum session.
     *
     * Native AI Megpoid primary-state construction supplies hopSamples from
     * render-root +0x0C, windowCoreLength from +0x61C, and the odd-bin
     * inversion flag from +0x620. Its windowShapeMode is zero because the
     * native caller zero-initializes the mode argument. The alternate state
     * may explicitly pass render-root +0x3418. These are render-state values,
     * not fixed VTB2 model dimensions.
     */
    fun createCarrierSpectrumSession(
        hopSamples: Int,
        windowCoreLength: Int,
        invertOddComplexBins: Boolean,
        windowShapeMode: Int = 0,
        randomSeed: Int = S5MegpoidCarrierSpectrumSession.NATIVE_RANDOM_SEED
    ): S5MegpoidCarrierSpectrumSession =
        S5MegpoidCarrierSpectrumSession(
            fftSize = spectrumOutputShape.fftSize,
            hopSamples = hopSamples,
            windowCoreLength = windowCoreLength,
            windowShapeMode = windowShapeMode,
            invertOddComplexBins = invertOddComplexBins,
            randomSeed = randomSeed
        )

    /**
     * Creates the carrier/noise FFT session for the normal AI Megpoid V7
     * primary-state path. The blank render-root constructor leaves +0x61C
     * (window core length) and +0x620 (odd-bin inversion) at zero/false;
     * the native wrapper uses a null input pointer and seed 12345.
     *
     * This path is independent of the periodic excitation FFT gate.
     */
    fun createNativeMegpoidCarrierSpectrumSession(): S5MegpoidCarrierSpectrumSession =
        createCarrierSpectrumSession(
            hopSamples = runtimeOptions.param3,
            windowCoreLength = 0,
            invertOddComplexBins = false,
            windowShapeMode = 0,
            randomSeed = S5MegpoidCarrierSpectrumSession.NATIVE_RANDOM_SEED
        )

    /**
     * Converts a complete, already windowed native-size excitation frame to
     * one-sided complex bins. This requires fftSize samples (1024 for the
     * supplied Megpoid model); it does not assemble the 320-sample chunk into
     * a frame or manage the separate native excitation-history ring.
     */
    fun transformWindowedExcitationFrame(windowedFrame: FloatArray): FloatArray {
        require(windowedFrame.size == spectrumOutputShape.fftSize) {
            "Excitation FFT input must contain exactly ${spectrumOutputShape.fftSize} windowed samples."
        }
        return S5MegpoidForwardRealFft(spectrumOutputShape.fftSize).transform(windowedFrame)
    }
    /** Creates a fresh stateful output executor for one render/utterance. */
    fun createSpectralOverlapAdd(
        inverseFftKernel: S5MegpoidInverseRealFftKernel? = null
    ): S5MegpoidSpectralOverlapAdd =
        outputTransformInputs.createSpectralOverlapAdd(inverseFftKernel)

    /**
     * Creates a checked output session that accepts one model-produced
     * interleaved complex spectrum per frame and preserves overlap history
     * until reset or utterance completion.
     */
    fun createSpectralOutputSession(
        inverseFftKernel: S5MegpoidInverseRealFftKernel? = null
    ): PreparedMegpoidSpectralOutputSession {
        val transformInputs = outputTransformInputs
        return PreparedMegpoidSpectralOutputSession(
            spectrumShape = spectrumOutputShape,
            outputSamples = transformInputs.outputSamplesAtRoot0C,
            overlapAdd = transformInputs.createSpectralOverlapAdd(inverseFftKernel)
        )
    }

    /** Creates a spectral output session with the trace-derived native inverse FFT selected. */
    fun createNativeMegpoidSpectralOutputSession(): PreparedMegpoidSpectralOutputSession =
        createSpectralOutputSession(createNativeMegpoidInverseRealFftKernel())

    /**
     * Consumes the last two output-head feature planes using the encoding
     * selected by this loaded AI Megpoid model's VTB2 runtime options.
     */
    fun processModelOutputPlanes(
        outputSession: PreparedMegpoidSpectralOutputSession,
        firstFeaturePlane: FloatArray,
        secondFeaturePlane: FloatArray
    ): FloatArray = outputSession.processModelOutputPlanes(
        firstFeaturePlane = firstFeaturePlane,
        secondFeaturePlane = secondFeaturePlane,
        runtimeOptions = runtimeOptions
    )

    val scheduledNotes: List<VsmScheduledNote>
        get() = inputSchedules.flatMap { schedule ->
            schedule.chunks.flatMap { chunk -> chunk.noteStarts }
        }

    /** Lexical token view; it does not turn editor phoneme text into timed phones. */
    val lyricTokensByTrackAndNote: Map<String, List<String>>
        get() = scheduledNotes.associate { note ->
            "${note.trackId}:${note.noteId}" to note.lyricTokens
        }

    val scheduledNoteCount: Int
        get() = scheduledNotes.size

    /** Exact Dense input/output widths derived from the loaded Megpoid model tensors. */
    val denseProjectionDimensionsFromModel: S5MegpoidDenseProjectionDimensions
        get() = modelPackage.preResidualTensorIndex.resolveDenseProjectionDimensionsFromModel()

    /** Phone-feature row width required by this model's first Dense operator. */
    val requiredPhoneFeatureWidth: Int
        get() = denseProjectionDimensionsFromModel.inputFeatures

    /**
     * Preview Korean lyric-to-phone mapping for this schedule.
     *
     * The returned labels are diagnostic only because the upstream Korean
     * source-flag and intermediate-transformation stages remain unported.
     */
    fun previewKoreanG2p(
        schedule: VsmRenderSchedule,
        language: String
    ): List<KoreanG2pScheduledNotePreview> =
        KoreanG2pPreviewEngine.previewSchedule(schedule, language)

    /** Builds part modulation using the validated VTB2 mask and threshold flags. */
    /**
     * Builds the four-part modulation table for the actual one-sided
     * spectral frame. This intentionally uses 513 bins for AI Megpoid V7,
     * not the 520-position eight-aligned sequence tensor.
     */
    fun prepareMultipartOutputModulationForSpectralFrame(
        fundamentalFrequencyHz: Float,
        thetaCenterRadians: Float,
        coordinateKernel: S5MegpoidMultipartCoordinateKernel =
            S5MegpoidMultipartCoordinateKernel.SIMD_SSE_TABLE_TRUNCATION
    ): S5MegpoidMultipartOutputModulation =
        prepareMultipartOutputModulation(
            positionCount = spectrumOutputShape.complexBinCount,
            fundamentalFrequencyHz = fundamentalFrequencyHz,
            thetaCenterRadians = thetaCenterRadians,
            coordinateKernel = coordinateKernel
        )

    /**
     * Prepares one spectral-frame modulation table from the exact delayed
     * theta_ctr/F0 pair selected by the native render-state history ring.
     */
    fun prepareMultipartOutputModulationForSpectralFrame(
        delayedThetaAndF0: S5MegpoidDelayedThetaCenterFrame,
        coordinateKernel: S5MegpoidMultipartCoordinateKernel =
            S5MegpoidMultipartCoordinateKernel.SIMD_SSE_TABLE_TRUNCATION
    ): S5MegpoidMultipartOutputModulation =
        runtimeOptions.buildMultipartOutputModulation(
            positionCount = spectrumOutputShape.complexBinCount,
            delayedThetaAndF0 = delayedThetaAndF0,
            coordinateKernel = coordinateKernel
        )

    fun prepareMultipartOutputModulation(
        positionCount: Int,
        fundamentalFrequencyHz: Float,
        thetaCenterRadians: Float,
        coordinateKernel: S5MegpoidMultipartCoordinateKernel =
            S5MegpoidMultipartCoordinateKernel.SIMD_SSE_TABLE_TRUNCATION
    ): S5MegpoidMultipartOutputModulation =
        runtimeOptions.buildMultipartOutputModulation(
            positionCount = positionCount,
            fundamentalFrequencyHz = fundamentalFrequencyHz,
            thetaCenterRadians = thetaCenterRadians,
            coordinateKernel = coordinateKernel
        )

    /**
     * Extracts the D00 part-specific real/imaginary feature pairs from the
     * active post-residual output tensor. The model options determine D00.
     */
    fun splitMultipartOutputFeatures(
        outputFeatureMajor: FloatArray,
        positionCount: Int
    ): S5MegpoidMultipartFeaturePlanes {
        check(runtimeOptions.usesMultiPartOutputHead) {
            "The selected voicebank does not use the multipart output path."
        }
        return S5MegpoidMultipartFeaturePlaneExtractor.extract(
            outputFeatureMajor = outputFeatureMajor,
            partCount = runtimeOptions.paramD00,
            positionCount = positionCount
        )
    }

    /**
     * Applies each part's own complex feature pair with its part-major
     * rotation/gain table, accumulating one interleaved complex spectrum.
     */
    fun accumulateMultipartComplexOutput(
        outputFeatureMajor: FloatArray,
        positionCount: Int,
        modulation: S5MegpoidMultipartOutputModulation
    ): FloatArray {
        require(modulation.partCount == runtimeOptions.paramD00) {
            "Multipart modulation part count does not match the active model options."
        }
        require(modulation.positionCount == positionCount) {
            "Multipart modulation position count does not match the output feature tensor."
        }
        val featurePlanes = splitMultipartOutputFeatures(outputFeatureMajor, positionCount)
        val accumulator = featurePlanes.newInterleavedComplexAccumulator()
        featurePlanes.accumulateInto(accumulator, modulation)
        return accumulator
    }

    /**
     * Accumulates the spectral-bin prefix of the active multipart head.
     *
     * The sequence graph may emit an eight-position-aligned tensor (520
     * positions for a 513-bin frame). Native FUN_1800c7ad0 keeps that source
     * stride while each part loop reads only bins 0 until spectralBinCount.
     * This method mirrors that layout rather than resizing the feature rows.
     */
    fun accumulateMultipartComplexOutputPrefix(
        outputFeatureMajor: FloatArray,
        sourcePositionCount: Int,
        spectralBinCount: Int,
        modulation: S5MegpoidMultipartOutputModulation
    ): FloatArray {
        check(runtimeOptions.usesMultiPartOutputHead) {
            "The selected voicebank does not use the multipart output head."
        }
        require(sourcePositionCount >= spectralBinCount && spectralBinCount > 0) {
            "Aligned multipart feature rows must contain at least the active spectral-bin count."
        }
        require(modulation.partCount == runtimeOptions.paramD00 &&
            modulation.positionCount == spectralBinCount) {
            "Multipart modulation must match the active part count and spectral-bin count."
        }
        val featurePlanes = S5MegpoidMultipartFeaturePlaneExtractor.extractPrefix(
            outputFeatureMajor = outputFeatureMajor,
            partCount = runtimeOptions.paramD00,
            sourcePositionCount = sourcePositionCount,
            outputPositionCount = spectralBinCount
        )
        val accumulator = featurePlanes.newInterleavedComplexAccumulator()
        featurePlanes.accumulateInto(accumulator, modulation)
        return accumulator
    }

    /**
     * Executes the already-prepared active multipart spectral frame through
     * carrier fusion (when enabled) and the stateful inverse-FFT/overlap-add
     * session. Returns one PCM block.
     *
     * The caller must still provide the actual active multipart feature tensor
     * and, for AI Megpoid's enabled carrier path, the two independent upstream
     * carrier inputs. This method intentionally does not fake the VTMG/
     * interpolation output or carrier generator.
     */
    @Synchronized
    fun processMultipartOutputFrameToPcm(
        outputFeatureMajor: FloatArray,
        positionCount: Int,
        modulation: S5MegpoidMultipartOutputModulation,
        spectralOutputSession: PreparedMegpoidSpectralOutputSession,
        carrierFrame: S5MegpoidCarrierFusionFrameInput? = null,
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel
    ): FloatArray {
        val spectralBinCount = spectralOutputSession.complexBinCount
        require(positionCount >= spectralBinCount) {
            "Active multipart feature planes contain $positionCount positions; " +
                "the native spectral head consumes $spectralBinCount."
        }
        require(modulation.positionCount == spectralBinCount &&
            modulation.partCount == runtimeOptions.paramD00) {
            "Multipart modulation must match the active spectral-bin and part counts."
        }

        val spectrum = accumulateMultipartComplexOutputPrefix(
            outputFeatureMajor = outputFeatureMajor,
            sourcePositionCount = positionCount,
            spectralBinCount = spectralBinCount,
            modulation = modulation
        )

        if (carrierFusionEnabled) {
            val input = requireNotNull(carrierFrame) {
                "AI Megpoid enables carrier fusion; an explicit carrier frame input is required."
            }
            require(input.workspace.geometry.carrierPositions == positionCount &&
                input.workspace.geometry.spectrumBins == spectralBinCount) {
                "Carrier workspace must retain the full source-position stride and the separate spectral-bin count."
            }
            processCarrierFusionFrame(
                workspace = input.workspace,
                outputInterleaved = spectrum,
                inputFeatureMajor = input.inputFeatureMajor,
                carrierHistoryFirstPlane = input.carrierHistoryFirstPlane,
                carrierHistorySecondPlane = input.carrierHistorySecondPlane,
                scale = input.scale,
                amplitude = input.amplitude,
                activeParameters = input.activeParameters ?: prepareCarrierFusionActiveParameters(),
                gemm = gemm
            )
        } else {
            require(carrierFrame == null) {
                "Carrier frame input was supplied but this voicebank disables carrier fusion."
            }
        }

        return spectralOutputSession.processSpectrumFrame(spectrum)
    }

    /**
     * Resets both stateful stages used by processMultipartOutputFrameToPcm()
     * at an utterance boundary. The explicit-phone/sequence sessions have
     * their own resetHistory() and are reset by their owner.
     */
    @Synchronized
    fun resetMultipartOutputFrameState(
        spectralOutputSession: PreparedMegpoidSpectralOutputSession,
        carrierWorkspace: S5MegpoidCarrierFusionWorkspace? = null,
        carrierSpectrumSession: S5MegpoidCarrierSpectrumSession? = null
    ) {
        spectralOutputSession.reset()
        carrierWorkspace?.resetHistory()
        carrierSpectrumSession?.reset()
    }

    /** Actual terminal spectrum representation read from this singer's VTB2 options. */
    val terminalSpectrumEncoding: S5MegpoidSpectrumFrameEncoding
        get() = runtimeOptions.terminalSpectrumEncoding

    /** Whether the independent native carrier-fusion branch is active. */
    val carrierFusionEnabled: Boolean
        get() = runtimeOptions.carrierFusionEnabled

    /** True only when the native non-multi-part Dense fallback branch is selected. */
    val postResidualFallbackHeadActive: Boolean
        get() = !runtimeOptions.usesMultiPartOutputHead

    /** Builds the non-multi-part fallback output head only when its native branch is selected. */
    fun preparePostResidualFallbackStage(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidPostResidualFallbackStage {
        check(postResidualFallbackHeadActive) {
            "The loaded Megpoid options select the multi-part output head, not the fallback Dense head."
        }
        return modelPackage.preparePostResidualFallbackStage(tensorDecoder)
    }

    /**
     * Builds the active 32-to-D00*2 post-residual projection. This is distinct
     * from the non-multipart fallback descriptor even though both branches
     * share the same four source tensors in VTB2.
     */
    fun prepareActiveMultipartProjectionStage(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidActiveMultipartProjectionStage {
        check(runtimeOptions.usesMultiPartOutputHead) {
            "The selected voicebank does not use the active multipart output head."
        }
        return modelPackage.prepareActiveMultipartProjectionStage(tensorDecoder)
    }

    /**
     * Converts a feature-major 32-channel tensor into the eight active
     * real/imaginary feature rows consumed by the native four-part loop.
     */
    fun projectActiveMultipartFeatures(
        inputFeatureMajor: FloatArray,
        positions: Int,
        stage: S5MegpoidActiveMultipartProjectionStage =
            prepareActiveMultipartProjectionStage(),
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel
    ): FloatArray {
        check(runtimeOptions.usesMultiPartOutputHead) {
            "The selected voicebank does not use the active multipart output head."
        }
        require(stage.inputFeatures == 32 &&
            stage.outputFeatures == runtimeOptions.postResidualHeadFeatureWidth) {
            "The active multipart projection dimensions do not match this voicebank."
        }
        return stage.forward(
            inputFeatureMajor = inputFeatureMajor,
            positions = positions,
            gemm = gemm,
            statistics = statistics
        )
    }

    /**
     * Accepts the actual output object returned by the Megpoid sequence
     * pipeline. Native render state stores this as the final +0xE0 slot and
     * forwards its [32][positions] tensor directly to the active 32-to-8
     * output projection.
     */
    fun projectActiveMultipartFeatures(
        sequenceOutput: S5MegpoidSequenceTransitionOutput,
        stage: S5MegpoidActiveMultipartProjectionStage =
            prepareActiveMultipartProjectionStage(),
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel
    ): FloatArray {
        require(stage.inputFeatures == 32 &&
            stage.outputFeatures == runtimeOptions.postResidualHeadFeatureWidth) {
            "The active projection dimensions do not match this voicebank's multipart output options."
        }
        return stage.forward(
            sequenceOutput = sequenceOutput,
            gemm = gemm,
            statistics = statistics
        )
    }

    /**
     * Runs the native active multipart output path from the final sequence slot.
     *
     * The Alternate sequence graph emits eight-position-aligned output
     * (520 positions for a 513-bin spectrum). Native first projects the full
     * [32][520] sequence tensor to [8][520], then each of four part loops reads
     * only the first 513 values from its real/imaginary pair. The trailing
     * alignment padding is not interpolated into the spectral frame.
     */
    @Synchronized
    fun processActiveMultipartSequenceOutputFrameToPcm(
        sequenceOutput: S5MegpoidSequenceTransitionOutput,
        modulation: S5MegpoidMultipartOutputModulation,
        spectralOutputSession: PreparedMegpoidSpectralOutputSession,
        carrierFrame: S5MegpoidCarrierFusionFrameInput? = null,
        stage: S5MegpoidActiveMultipartProjectionStage =
            prepareActiveMultipartProjectionStage(),
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel
    ): FloatArray {
        val spectralBinCount = spectralOutputSession.complexBinCount
        require(sequenceOutput.channels == 32 &&
            sequenceOutput.positions >= spectralBinCount &&
            sequenceOutput.positions % 8 == 0) {
            "AI Megpoid sequence output must be a 32-channel, eight-position-aligned tensor " +
                "containing at least $spectralBinCount positions."
        }
        require(sequenceOutput.features.size.toLong() ==
            32L * sequenceOutput.positions.toLong()) {
            "Sequence output storage does not match its [32][positions] dimensions."
        }
        require(modulation.positionCount == spectralBinCount &&
            modulation.partCount == runtimeOptions.paramD00) {
            "Multipart modulation must match the active spectral-bin and part counts."
        }
        val activeFeatures = projectActiveMultipartFeatures(
            sequenceOutput = sequenceOutput,
            stage = stage,
            gemm = gemm,
            statistics = statistics
        )
        return processMultipartOutputFrameToPcm(
            outputFeatureMajor = activeFeatures,
            positionCount = sequenceOutput.positions,
            modulation = modulation,
            spectralOutputSession = spectralOutputSession,
            carrierFrame = carrierFrame,
            gemm = gemm
        )
    }

    /**
     * Full active sequence-output entry point with the native carrier-source
     * buffer supplied as interleaved complex bins. The final 32-channel
     * sequence tensor is reused at its full carrier-position stride as the
     * carrier Dense input. The separate complex carrier spectrum is split to
     * the two D80 history planes, whose length remains the one-sided bin count.
     *
     * The carrier Dense projection retains the full sequence-position stride
     * (for example 520), while the carrier history/output spectrum remains
     * sized to the one-sided bin count (513).
     */
    @Synchronized
    fun processActiveMultipartSequenceOutputFrameWithCarrierSpectrumToPcm(
        sequenceOutput: S5MegpoidSequenceTransitionOutput,
        modulation: S5MegpoidMultipartOutputModulation,
        spectralOutputSession: PreparedMegpoidSpectralOutputSession,
        carrierWorkspace: S5MegpoidCarrierFusionWorkspace,
        interleavedCarrierSpectrum: FloatArray,
        carrierScale: Float,
        carrierAmplitude: Float,
        carrierParameters: S5MegpoidCarrierFusionActiveParameters? = null,
        projectionStage: S5MegpoidActiveMultipartProjectionStage =
            prepareActiveMultipartProjectionStage(),
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel
    ): FloatArray {
        check(carrierFusionEnabled) {
            "The selected voicebank runtime options do not enable carrier fusion."
        }
        val spectralBinCount = spectralOutputSession.complexBinCount
        require(sequenceOutput.channels == carrierWorkspace.geometry.inputFeatures &&
            sequenceOutput.positions >= spectralBinCount &&
            sequenceOutput.positions % 8 == 0) {
            "Carrier input requires an eight-position-aligned sequence tensor with at least " +
                "$spectralBinCount positions."
        }
        require(carrierWorkspace.geometry.carrierPositions == sequenceOutput.positions &&
            carrierWorkspace.geometry.spectrumBins == spectralBinCount) {
            "Carrier workspace must retain the full sequence-position stride and the separate spectral-bin count."
        }
        val carrierFrame = S5MegpoidCarrierFusionFrameInput
            .fromSequenceOutputAndInterleavedCarrierSpectrum(
                workspace = carrierWorkspace,
                sequenceOutput = sequenceOutput,
                carrierSpectrumInterleaved = interleavedCarrierSpectrum,
                scale = carrierScale,
                amplitude = carrierAmplitude,
                activeParameters = carrierParameters
            )
        return processActiveMultipartSequenceOutputFrameToPcm(
            sequenceOutput = sequenceOutput,
            modulation = modulation,
            spectralOutputSession = spectralOutputSession,
            carrierFrame = carrierFrame,
            stage = projectionStage,
            gemm = gemm,
            statistics = statistics
        )
    }

    /**
     * Full active frame path using the native b140 -> b4a0 carrier generator.
     * The generator emits a delayed, windowed Gaussian-noise spectrum; the
     * existing carrier adapter splits it into D80's two planar history inputs.
     *
     * [carrierInputSamples] corresponds to b4a0's optional input pointer.
     * Leave it null for the b140 wrapper's native Gaussian source.
     */
    @Synchronized
    fun processActiveMultipartSequenceOutputFrameWithCarrierGeneratorToPcm(
        sequenceOutput: S5MegpoidSequenceTransitionOutput,
        modulation: S5MegpoidMultipartOutputModulation,
        spectralOutputSession: PreparedMegpoidSpectralOutputSession,
        carrierWorkspace: S5MegpoidCarrierFusionWorkspace,
        carrierSpectrumSession: S5MegpoidCarrierSpectrumSession,
        carrierScale: Float,
        carrierAmplitude: Float,
        carrierInputSamples: FloatArray? = null,
        carrierParameters: S5MegpoidCarrierFusionActiveParameters? = null,
        projectionStage: S5MegpoidActiveMultipartProjectionStage =
            prepareActiveMultipartProjectionStage(),
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel
    ): FloatArray {
        check(carrierFusionEnabled) {
            "The selected voicebank runtime options do not enable carrier fusion."
        }
        require(carrierSpectrumSession.fftSize == spectrumOutputShape.fftSize &&
            carrierSpectrumSession.fftSize == spectralOutputSession.fftSize) {
            "Carrier generator, model and spectral output FFT sizes must match."
        }
        require(sequenceOutput.channels == 32 &&
            sequenceOutput.channels == carrierWorkspace.geometry.inputFeatures &&
            sequenceOutput.positions >= spectralOutputSession.complexBinCount &&
            sequenceOutput.positions % 8 == 0) {
            "Carrier generator input requires the native 32-channel, eight-position-aligned sequence tensor with at least " +
                "${spectralOutputSession.complexBinCount} positions."
        }
        require(carrierWorkspace.geometry.carrierPositions == sequenceOutput.positions &&
            carrierWorkspace.geometry.spectrumBins == spectralOutputSession.complexBinCount) {
            "Carrier workspace must retain the full sequence-position stride and the separate spectral-bin count."
        }

        // Validate every caller-owned tensor/control before the carrier
        // generator advances its random stream, sample cursor or history ring.
        // The downstream PCM path repeats these checks at its own API boundary;
        // doing the preflight here keeps an invalid request from consuming a
        // carrier frame before it is rejected.
        require(sequenceOutput.features.size.toLong() ==
            sequenceOutput.channels.toLong() * sequenceOutput.positions.toLong() &&
            sequenceOutput.features.all { it.isFinite() }) {
            "Carrier sequence features must match [channels][positions] and contain only finite values."
        }
        require(modulation.positionCount == spectralOutputSession.complexBinCount &&
            modulation.partCount == runtimeOptions.paramD00) {
            "Carrier-path modulation must match the active spectral-bin and part counts."
        }
        require(projectionStage.inputFeatures == 32 &&
            projectionStage.outputFeatures == runtimeOptions.postResidualHeadFeatureWidth) {
            "The active multipart projection geometry does not match the selected voicebank."
        }
        require(carrierScale.isFinite() && carrierAmplitude.isFinite()) {
            "Carrier scale and amplitude must be finite."
        }
        require(carrierInputSamples == null ||
            (carrierInputSamples.size == carrierSpectrumSession.hopSamples &&
                carrierInputSamples.all { it.isFinite() })) {
            "Carrier generator input must contain one finite native hop."
        }
        require(carrierParameters == null ||
            carrierParameters.inputFeatures == carrierWorkspace.geometry.inputFeatures) {
            "Carrier active parameters do not match the workspace input width."
        }

        val carrierSpectrum = carrierSpectrumSession.processFrame(carrierInputSamples)
        return processActiveMultipartSequenceOutputFrameWithCarrierSpectrumToPcm(
            sequenceOutput = sequenceOutput,
            modulation = modulation,
            spectralOutputSession = spectralOutputSession,
            carrierWorkspace = carrierWorkspace,
            interleavedCarrierSpectrum = carrierSpectrum,
            carrierScale = carrierScale,
            carrierAmplitude = carrierAmplitude,
            carrierParameters = carrierParameters,
            projectionStage = projectionStage,
            gemm = gemm,
            statistics = statistics
        )
    }

    /**
     * Applies the active model-backed 32-to-8 projection and then runs the
     * existing four-part modulation, optional carrier fusion, inverse FFT and
     * overlap-add frame path.
     *
     * The input tensor must already be the native render-context feature
     * matrix [32][positions]. The active model projection runs over the full
     * source positions; the native multipart head then consumes only the
     * leading spectral-bin prefix from each resulting feature plane.
     */
    @Synchronized
    fun processActiveMultipartFeatureFrameToPcm(
        inputFeatureMajor: FloatArray,
        positionCount: Int,
        modulation: S5MegpoidMultipartOutputModulation,
        spectralOutputSession: PreparedMegpoidSpectralOutputSession,
        carrierFrame: S5MegpoidCarrierFusionFrameInput? = null,
        stage: S5MegpoidActiveMultipartProjectionStage =
            prepareActiveMultipartProjectionStage(),
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel
    ): FloatArray {
        require(positionCount >= spectralOutputSession.complexBinCount) {
            "Active feature input must contain at least the spectral session's " +
                "${spectralOutputSession.complexBinCount} positions."
        }
        require(inputFeatureMajor.size.toLong() == 32L * positionCount.toLong()) {
            "The native active output projection expects a [32][positionCount] input matrix."
        }
        require(modulation.positionCount == spectralOutputSession.complexBinCount &&
            modulation.partCount == runtimeOptions.paramD00) {
            "Multipart modulation must match the active spectral-bin and part counts."
        }

        val activeFeatures = projectActiveMultipartFeatures(
            inputFeatureMajor = inputFeatureMajor,
            positions = positionCount,
            stage = stage,
            gemm = gemm,
            statistics = statistics
        )
        return processMultipartOutputFrameToPcm(
            outputFeatureMajor = activeFeatures,
            positionCount = positionCount,
            modulation = modulation,
            spectralOutputSession = spectralOutputSession,
            carrierFrame = carrierFrame,
            gemm = gemm
        )
    }

    /** Exact optional carrier tensor references; null when this voicebank disables carrier fusion. */
    val carrierFusionTensorIndex: S5MegpoidCarrierFusionTensorIndex?
        get() = modelPackage.carrierFusionTensorIndex

    /** Prepares the 32-input / 2-output carrier Dense layer when carrier fusion is enabled. */
    fun prepareCarrierFusionFallbackDenseProjection(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidDenseProjection {
        check(carrierFusionEnabled) {
            "Carrier fusion is disabled by the selected voicebank runtime options."
        }
        return modelPackage.prepareCarrierFusionFallbackDenseProjection(tensorDecoder)
    }

    /** Builds the active carrier matrix and affine controls from this singer's VTB2 tensors. */
    fun prepareCarrierFusionActiveParameters(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder
    ): S5MegpoidCarrierFusionActiveParameters {
        check(carrierFusionEnabled) {
            "Carrier fusion is disabled by the selected voicebank runtime options."
        }
        return modelPackage.prepareCarrierFusionActiveParameters(tensorDecoder)
    }

    /** Runs the active model-backed carrier GEMM and native affine-control step. */
    fun projectCarrierConditionedFeatures(
        workspace: S5MegpoidCarrierFusionWorkspace,
        inputFeatureMajor: FloatArray,
        scale: Float,
        amplitude: Float,
        activeParameters: S5MegpoidCarrierFusionActiveParameters =
            prepareCarrierFusionActiveParameters(),
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel
    ): FloatArray {
        check(carrierFusionEnabled) {
            "Carrier fusion is disabled by the selected voicebank runtime options."
        }
        return workspace.projectCarrierConditionedFeatures(
            inputFeatureMajor = inputFeatureMajor,
            activeParameters = activeParameters,
            scale = scale,
            amplitude = amplitude,
            gemm = gemm
        )
    }

    /**
     * Applies one active carrier-history frame to an existing multipart
     * complex accumulator. The incoming history planes are produced by the
     * separate carrier generator; they are not the D74 projection output.
     */
    fun processCarrierFusionFrame(
        workspace: S5MegpoidCarrierFusionWorkspace,
        outputInterleaved: FloatArray,
        inputFeatureMajor: FloatArray,
        carrierHistoryFirstPlane: FloatArray,
        carrierHistorySecondPlane: FloatArray,
        scale: Float,
        amplitude: Float,
        activeParameters: S5MegpoidCarrierFusionActiveParameters =
            prepareCarrierFusionActiveParameters(),
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel
    ): FloatArray {
        check(carrierFusionEnabled) {
            "Carrier fusion is disabled by the selected voicebank runtime options."
        }
        require(activeParameters.inputFeatures == workspace.geometry.inputFeatures) {
            "Carrier parameters and workspace feature widths do not match."
        }
        return workspace.processActiveCarrierFrame(
            outputInterleaved = outputInterleaved,
            inputFeatureMajor = inputFeatureMajor,
            carrierHistoryFirstPlane = carrierHistoryFirstPlane,
            carrierHistorySecondPlane = carrierHistorySecondPlane,
            activeParameters = activeParameters,
            scale = scale,
            amplitude = amplitude,
            gemm = gemm
        )
    }

    /**
     * Creates the active carrier workspace directly from the final sequence
     * output geometry. This prevents callers from accidentally substituting
     * the 513 spectral-bin count for the 520-position carrier Dense stride.
     */
    fun createCarrierFusionWorkspaceForSequenceOutput(
        sequenceOutput: S5MegpoidSequenceTransitionOutput,
        historySlotsFromRoot181: Int,
        historySlotsFromRoot182: Int
    ): S5MegpoidCarrierFusionWorkspace {
        check(carrierFusionEnabled) {
            "Carrier fusion is disabled by the selected voicebank runtime options."
        }
        val expectedInputFeatures = requireNotNull(carrierFusionTensorIndex) {
            "The active carrier tensor index is missing from this voicebank."
        }.resolveDenseDimensions().inputFeatures
        val spectralBinCount = spectrumOutputShape.complexBinCount
        require(sequenceOutput.channels == expectedInputFeatures &&
            sequenceOutput.positions > 0 &&
            sequenceOutput.positions >= spectralBinCount &&
            sequenceOutput.positions % 8 == 0 &&
            sequenceOutput.features.size.toLong() ==
            expectedInputFeatures.toLong() * sequenceOutput.positions.toLong()) {
            "Sequence output geometry does not match the active carrier Dense input and aligned spectral frame."
        }
        return createCarrierFusionWorkspace(
            carrierPositions = sequenceOutput.positions,
            historySlotsFromRoot181 = historySlotsFromRoot181,
            historySlotsFromRoot182 = historySlotsFromRoot182
        )
    }

    /** Builds the carrier Dense workspace using active render-context geometry. */
    fun createCarrierFusionWorkspace(
        carrierPositions: Int,
        historySlotsFromRoot181: Int,
        historySlotsFromRoot182: Int
    ): S5MegpoidCarrierFusionWorkspace {
        check(carrierFusionEnabled) {
            "Carrier fusion is disabled by the selected voicebank runtime options."
        }
        return modelPackage.createCarrierFusionWorkspace(
            carrierPositions = carrierPositions,
            historySlotsFromRoot181 = historySlotsFromRoot181,
            historySlotsFromRoot182 = historySlotsFromRoot182
        )
    }

    fun prepareAlignedPhoneFeatures(
        phoneEvents: List<VsmPhoneEvent>,
        minimumPhoneSeconds: Float,
        maximumPhoneSeconds: Float
    ): List<VsmAlignedPhoneFeature> =
        VsmAlignedPhoneFeaturePreparer.prepare(
            source = phoneEvents,
            minimumPhoneSeconds = minimumPhoneSeconds,
            maximumPhoneSeconds = maximumPhoneSeconds
        )

    /**
     * Builds the recovered mode-0 phone input matrix once actual aligned
     * phone events and the active render descriptor fields are available.
     */
    fun prepareDefaultPhoneFeatureMatrix(
        phoneEvents: List<VsmPhoneEvent>,
        layout: S5ApiDefaultPhoneFeatureLayout,
        minimumPhoneSeconds: Float,
        maximumPhoneSeconds: Float
    ): S5ApiDefaultPhoneFeatureMatrix {
        val aligned = prepareAlignedPhoneFeatures(
            phoneEvents = phoneEvents,
            minimumPhoneSeconds = minimumPhoneSeconds,
            maximumPhoneSeconds = maximumPhoneSeconds
        )
        return S5ApiDefaultPhoneFeatureMatrixBuilder.build(aligned, layout)
    }

    /**
     * Builds mode-0 phone rows and resolves the first model-backed Dense
     * operator from real tensor element counts. Phone timing and render
     * descriptor values must be supplied; none are inferred or fabricated.
     */
    fun preparePhoneInputForDense(
        phoneEvents: List<VsmPhoneEvent>,
        layout: S5ApiDefaultPhoneFeatureLayout,
        minimumPhoneSeconds: Float,
        maximumPhoneSeconds: Float
    ): PreparedMegpoidPhoneInput {
        val matrix = prepareDefaultPhoneFeatureMatrix(
            phoneEvents = phoneEvents,
            layout = layout,
            minimumPhoneSeconds = minimumPhoneSeconds,
            maximumPhoneSeconds = maximumPhoneSeconds
        )
        require(matrix.rowCount > 0) { "There are no aligned phone events to prepare." }
        val dimensions = denseProjectionDimensionsFromModel
        require(matrix.rowWidth == dimensions.inputFeatures) {
            "The active phone-feature layout produces ${matrix.rowWidth} values per phone, " +
                "but the loaded Megpoid Dense tensor requires ${dimensions.inputFeatures}. " +
                "Recover the active S5API phone-layout descriptor before inference."
        }
        val stage = modelPackage.preparePreResidualDenseNormalizationStageFromModel()
        return PreparedMegpoidPhoneInput(matrix, dimensions, stage)
    }

    /** Uses the exact mode-0 render-context descriptor as one validated value object. */
    fun preparePhoneInputForDense(
        phoneEvents: List<VsmPhoneEvent>,
        descriptor: S5ApiDefaultPhoneFeatureDescriptor
    ): PreparedMegpoidPhoneInput =
        preparePhoneInputForDense(
            phoneEvents = phoneEvents,
            layout = descriptor.requireDefaultMode0(),
            minimumPhoneSeconds = descriptor.minimumPhoneSecondsAt14,
            maximumPhoneSeconds = descriptor.maximumPhoneSecondsAt18
        )

    /**
     * Aligns explicit note phoneme strings to the scheduled sample timeline,
     * then builds the checked phone-feature matrix and model-backed Dense stage.
     *
     * This is deliberately not G2P: every note must already contain explicit
     * phone labels. The active feature layout and duration limits are supplied
     * by the caller because their native render-context descriptor fields are
     * not yet fully populated by the Android port.
     */
    fun prepareExplicitPhoneInputForDense(
        schedule: VsmRenderSchedule,
        layout: S5ApiDefaultPhoneFeatureLayout,
        minimumPhoneSeconds: Float,
        maximumPhoneSeconds: Float
    ): PreparedMegpoidExplicitPhoneInput {
        val alignment = VsmNotePhoneAligner.alignExplicitPhonemes(schedule)
        require(alignment.events.isNotEmpty()) {
            "There are no timed phone events to feed into the Megpoid model."
        }
        val input = preparePhoneInputForDense(
            phoneEvents = alignment.events,
            layout = layout,
            minimumPhoneSeconds = minimumPhoneSeconds,
            maximumPhoneSeconds = maximumPhoneSeconds
        )
        return PreparedMegpoidExplicitPhoneInput(
            alignment = alignment,
            input = input
        )
    }

    /** Aligns explicit note phones and prepares features from a validated mode-0 descriptor. */
    fun prepareExplicitPhoneInputForDense(
        schedule: VsmRenderSchedule,
        descriptor: S5ApiDefaultPhoneFeatureDescriptor
    ): PreparedMegpoidExplicitPhoneInput {
        val alignment = VsmNotePhoneAligner.alignExplicitPhonemes(schedule)
        require(alignment.events.isNotEmpty()) {
            "There are no timed phone events to feed into the Megpoid model."
        }
        val input = preparePhoneInputForDense(
            phoneEvents = alignment.events,
            descriptor = descriptor
        )
        return PreparedMegpoidExplicitPhoneInput(
            alignment = alignment,
            input = input
        )
    }

    /**
     * Creates the native-selected Alternate model sequence path for AI Megpoid
     * V7. Reuses this prepared runtime's compiled residual blocks by default.
     */
    fun createAlternateSequenceTransitionPipeline(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        firstInputWorkspace: S5MegpoidWorkspaceSlot = S5MegpoidWorkspaceSlot.FIRST
    ): S5MegpoidAlternateSequenceTransitionPipeline =
        createMegpoidV7AlternateSequenceTransitionPipeline(
            tensorDecoder = tensorDecoder,
            firstInputWorkspace = firstInputWorkspace
        )

    /**
     * Creates a stateful endpoint from scheduled notes to the loaded
     * Megpoid V7 Dense/Temporal/Alternate/Residual graph. Explicit phone labels
     * and the active mode-0 render descriptor are still required.
     */
    fun createExplicitPhoneSequenceSession(
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        firstInputWorkspace: S5MegpoidWorkspaceSlot = S5MegpoidWorkspaceSlot.FIRST
    ): PreparedMegpoidExplicitPhoneSequenceSession =
        PreparedMegpoidExplicitPhoneSequenceSession(
            pipeline = createAlternateSequenceTransitionPipeline(
                tensorDecoder = tensorDecoder,
                firstInputWorkspace = firstInputWorkspace
            ),
            nativeCategoryIndex = modelPackage.nativePhoneCategoryIndex
        )

    /**
     * Runs every non-empty scheduled track through the loaded Megpoid
     * Dense/Temporal/Alternate/Residual graph using the explicit phonemes
     * stored on its notes.
     *
     * The scheduler preserves VEA's per-track order. A separate session is
     * created for each track so residual history cannot leak between singers
     * or track phrases. The caller must provide the active mode-0 descriptor;
     * missing note phonemes are rejected by VsmNotePhoneAligner and are never
     * silently replaced by the incomplete Korean preview mapper.
     *
     * Returned tensors are model sequence features ([32][positions], normally
     * eight-position aligned), not a final 513-bin spectrum or PCM audio.
     */
    fun processExplicitPhoneSequenceSchedules(
        descriptor: S5ApiDefaultPhoneFeatureDescriptor,
        epsilon: Float = S5MegpoidResidualBlockShape.DEFAULT_EPSILON,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        firstInputWorkspace: S5MegpoidWorkspaceSlot = S5MegpoidWorkspaceSlot.FIRST,
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel,
        eventControlForCategories2To13: Float? = null
    ): List<PreparedMegpoidTrackSequenceOutput> {
        val nonEmptySchedules = inputSchedules.mapNotNull { schedule ->
            val noteEvents = schedule.chunks.flatMap { it.noteStarts }
            if (noteEvents.isEmpty()) {
                null
            } else {
                val trackIds = noteEvents.map { it.trackId }.distinct()
                require(trackIds.size == 1) {
                    "One render schedule must contain note events from exactly one track."
                }
                trackIds.single() to schedule
            }
        }
        require(nonEmptySchedules.isNotEmpty()) {
            "The prepared runtime has no scheduled notes with explicit-phone input."
        }

        return nonEmptySchedules.map { (trackId, schedule) ->
            val session = createExplicitPhoneSequenceSession(
                tensorDecoder = tensorDecoder,
                firstInputWorkspace = firstInputWorkspace
            )
            PreparedMegpoidTrackSequenceOutput(
                trackId = trackId,
                result = session.process(
                    schedule = schedule,
                    descriptor = descriptor,
                    epsilon = epsilon,
                    gemm = gemm,
                    statistics = statistics,
                    eventControlForCategories2To13 = eventControlForCategories2To13
                )
            )
        }
    }

    fun createResidualBlockExecutor(
        firstInputWorkspace: S5MegpoidWorkspaceSlot = S5MegpoidWorkspaceSlot.FIRST
    ): S5MegpoidResidualBlockExecutor =
        S5MegpoidResidualBlockExecutor.fromCompiledBlocks(
            blocks = residualBlocks,
            firstInputWorkspace = firstInputWorkspace
        )
}
