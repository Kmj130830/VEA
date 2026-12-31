package com.kmj.vea.engine

/** Defensive, finite PCM result from the connected VTB2 note-to-spectrum path. */
class S5MegpoidIntegratedInferenceResult(
    val phoneSequenceResult: PreparedMegpoidExplicitPhoneSequenceResult,
    pcmSamples: FloatArray
) {
    private val pcm = pcmSamples.copyOf()

    init {
        require(pcm.isNotEmpty()) {
            "Integrated Megpoid inference must return at least one PCM sample."
        }
        require(pcm.all { it.isFinite() }) {
            "Integrated Megpoid inference returned non-finite PCM samples."
        }
    }

    val sampleCount: Int
        get() = pcm.size

    fun copyPcmSamples(): FloatArray = pcm.copyOf()
}

/**
 * Runtime-state inputs required to prepare the model's independent generic
 * S5API frame graph. These controls are deliberately explicit: they are
 * caller/render-state values, not values inferred from the VTB2 model mode.
 */
data class S5MegpoidOperatorPreparationOptions(
    val nativeTerminalMode: Int,
    val frameHiddenActivation: S5ApiFrameHiddenActivation,
    val clampLeakyReluToFour: Boolean,
    val finalTanhEnabled: Boolean,
    val frameProjectionBranchIndex: Int
) {
    init {
        require(frameProjectionBranchIndex >= 0) {
            "Frame projection branch index must be non-negative."
        }
    }
}

/** One independently prepared operator-parameter domain. */
enum class S5MegpoidOperatorPreparationDomain {
    VTB2_SEQUENCE_TRANSITIONS,
    VTB2_RESIDUAL_BLOCKS,
    VTB2_MULTIPART_OUTPUT_HEAD,
    VTB2_CARRIER_FUSION,
    VTMG_NAMED_LAYER_PROJECTIONS,
    VTMG_NATIVE_DESCRIPTOR_TABLE,
    VTB2_GENERIC_FRAME_GRAPH
}

/**
 * PREPARED means the selected model tensors and operator-ready structures
 * have been decoded and validated. NOT_ENABLED means the model explicitly
 * does not select that optional operator family.
 */
enum class S5MegpoidOperatorPreparationState {
    PREPARED,
    NOT_ENABLED
}

data class S5MegpoidOperatorPreparationGroup(
    val domain: S5MegpoidOperatorPreparationDomain,
    val state: S5MegpoidOperatorPreparationState,
    val itemCount: Int,
    val detail: String
) {
    init {
        require(itemCount >= 0)
        require(detail.isNotBlank())
        require(state != S5MegpoidOperatorPreparationState.PREPARED || itemCount > 0) {
            "A prepared operator domain must report at least one prepared item."
        }
    }
}

/**
 * Coverage of all model-backed operator domains currently identified for
 * the supplied AI Megpoid V7 package. Optional domains disabled by the model
 * count as accounted for, not as missing work.
 *
 * This is parameter/operator preparation coverage, not a claim that the
 * separate VTB2, VTMG and generic frame graphs are one connected forward pass.
 */
data class S5MegpoidOperatorPreparationReport(
    val groups: List<S5MegpoidOperatorPreparationGroup>,
    val unresolvedBindings: List<String>
) {
    init {
        require(groups.map { it.domain }.toSet().size == groups.size) {
            "Each operator-preparation domain must appear exactly once."
        }
        require(groups.map { it.domain }.toSet() == S5MegpoidOperatorPreparationDomain.entries.toSet()) {
            "The report must account for every known model operator domain."
        }
        require(unresolvedBindings.all { it.isNotBlank() })
    }

    val totalDomainCount: Int
        get() = groups.size

    val accountedDomainCount: Int
        get() = groups.count {
            it.state == S5MegpoidOperatorPreparationState.PREPARED ||
                it.state == S5MegpoidOperatorPreparationState.NOT_ENABLED
        }

    /** All known, selected model operator parameter sets have been prepared. */
    val operatorParameterPreparationPercent: Int
        get() = if (totalDomainCount == 0) 0 else {
            accountedDomainCount * 100 / totalDomainCount
        }

    val allKnownOperatorParametersPrepared: Boolean
        get() = operatorParameterPreparationPercent == 100

    /**
     * Remains false until the distinct model graphs have a trace-verified
     * descriptor/input/output mapping and can be executed as one graph.
     */
    val fullForwardGraphBindingVerified: Boolean
        get() = false
}

/**
 * Prepared operator assets for all currently identified AI Megpoid V7 model
 * domains. The component graphs intentionally remain separate where their
 * native descriptor relationship has not been verified.
 *
 * The native VTMG descriptor handle is owned by [ownerRuntime]. Keep that
 * PreparedMegpoidRuntime alive while using this object; closing the runtime
 * releases the native descriptor arena.
 */
class S5MegpoidModelOperatorPreparation internal constructor(
    private val ownerRuntime: PreparedMegpoidRuntime,
    private val nativeParameterSet: S5MegpoidNativeParameterSet,
    val sequencePipeline: S5MegpoidAlternateSequenceTransitionPipeline,
    val activeMultipartOutputStage: S5MegpoidActiveMultipartProjectionStage,
    val carrierFusionActiveParameters: S5MegpoidCarrierFusionActiveParameters?,
    val sharedVtmgGraphPlan: S5VtmgMegpoidGraphPlan,
    val genericFrameSession: S5ApiFrameModelFrameSession,
    val report: S5MegpoidOperatorPreparationReport
) {
    /**
     * The voicebank-bound phone session reuses this bundle's exact sequence
     * pipeline and model-native phone-category table. Its residual history
     * therefore remains continuous across successive note schedules.
     */
    private val explicitPhoneSequenceSession by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        PreparedMegpoidExplicitPhoneSequenceSession(
            pipeline = sequencePipeline,
            nativeCategoryIndex = ownerRuntime.modelPackage.nativePhoneCategoryIndex
        )
    }

    /** Runtime-owned native table containing all nine VTMG weight/bias pairs. */
    val nativeNamedLayerParameterSet: S5MegpoidNativeParameterSet
        get() {
            ownerRuntime.requireOpenForOperatorBundle()
            return nativeParameterSet
        }

    /**
     * Builds a complete native-layout VTB2 Dense input using the selected
     * model's actual Dense K dimension. Prefix lanes are supplied by the
     * caller in the native branch order; the phone panel remains the final
     * [feature][position] block.
     */
    fun buildDenseInputFrame(
        positions: Int,
        orderedPrefixPairsInNativeOrder: List<S5MegpoidDenseInputLanePair>,
        phonePanelFeatureWidth: Int,
        phonePanelFeatureMajor: FloatArray
    ): S5MegpoidDenseInputFrame {
        ownerRuntime.requireOpenForOperatorBundle()
        return S5MegpoidDenseInputFrameBuilder.build(
            positions = positions,
            expectedInputFeatures = sequencePipeline.inputFeatures,
            orderedPrefixPairsInNativeOrder = orderedPrefixPairsInNativeOrder,
            phonePanelFeatureWidth = phonePanelFeatureWidth,
            phonePanelFeatureMajor = phonePanelFeatureMajor
        )
    }

    /**
     * Builds the complete VTB2 Dense frame after running the selected
     * half-float phone-panel projection. Dense input width is obtained from
     * the selected model's own weight tensor; the supplied prefix lanes and
     * projection inputs retain their explicit native ordering.
     */
    fun buildDenseInputFrameWithHalfProjection(
        positions: Int,
        orderedPrefixPairsInNativeOrder: List<S5MegpoidDenseInputLanePair>,
        projectionWeights: S5MegpoidPhonePanelHalfProjectionWeights,
        activationWorkspace: FloatArray,
        additiveLaneEnabled: Boolean = false,
        additiveLane: FloatArray? = null,
        tanhEnabled: Boolean = false
    ): S5MegpoidDenseInputFrame {
        ownerRuntime.requireOpenForOperatorBundle()
        return S5MegpoidDenseInputFrameBuilder.buildWithHalfProjectedPhonePanel(
            positions = positions,
            expectedInputFeatures = sequencePipeline.inputFeatures,
            orderedPrefixPairsInNativeOrder = orderedPrefixPairsInNativeOrder,
            projectionWeights = projectionWeights,
            activationWorkspace = activationWorkspace,
            additiveLaneEnabled = additiveLaneEnabled,
            additiveLane = additiveLane,
            tanhEnabled = tanhEnabled
        )
    }

    /**
     * Builds the model-bound Dense frame from a VSM frame activation record.
     * The frame-state +0x24 value is passed unchanged to the native-equivalent
     * two-lane interpolation step; the activation K must match the selected
     * projection tensor's input width.
     */
    fun buildDenseInputFrameFromVsmActivationRecord(
        positions: Int,
        orderedPrefixPairsInNativeOrder: List<S5MegpoidDenseInputLanePair>,
        projectionWeights: S5MegpoidPhonePanelHalfProjectionWeights,
        activationRecord: S5MegpoidVsmPhonePanelActivationRecord,
        blendControlAtFrameState24: Float,
        paddedActivationTail: FloatArray =
            FloatArray(projectionWeights.shape.paddedInputFeatures - activationRecord.inputFeatures),
        additiveLaneEnabled: Boolean = false,
        additiveLane: FloatArray? = null,
        tanhEnabled: Boolean = false
    ): S5MegpoidDenseInputFrame {
        ownerRuntime.requireOpenForOperatorBundle()
        return S5MegpoidDenseInputFrameBuilder.buildWithVsmActivationRecord(
            positions = positions,
            expectedInputFeatures = sequencePipeline.inputFeatures,
            orderedPrefixPairsInNativeOrder = orderedPrefixPairsInNativeOrder,
            projectionWeights = projectionWeights,
            activationRecord = activationRecord,
            blendControlAtFrameState24 = blendControlAtFrameState24,
            paddedActivationTail = paddedActivationTail,
            additiveLaneEnabled = additiveLaneEnabled,
            additiveLane = additiveLane,
            tanhEnabled = tanhEnabled
        )
    }

    /**
     * Builds the selected model's Dense input from the native VSM activation
     * record and the complete 0x28-byte frame-state record. The interpolation
     * offset is read from frame-state +0x24, preserving the VSM mode-3 writer
     * behavior instead of asking the caller to restate the float manually.
     */
    fun buildDenseInputFrameFromVsmFrameStateRecord(
        positions: Int,
        orderedPrefixPairsInNativeOrder: List<S5MegpoidDenseInputLanePair>,
        projectionWeights: S5MegpoidPhonePanelHalfProjectionWeights,
        activationRecord: S5MegpoidVsmPhonePanelActivationRecord,
        frameStateRecord: ByteArray,
        paddedActivationTail: FloatArray =
            FloatArray(projectionWeights.shape.paddedInputFeatures - activationRecord.inputFeatures),
        additiveLaneEnabled: Boolean = false,
        additiveLane: FloatArray? = null,
        tanhEnabled: Boolean = false
    ): S5MegpoidDenseInputFrame {
        ownerRuntime.requireOpenForOperatorBundle()
        return S5MegpoidDenseInputFrameBuilder.buildWithVsmFrameStateRecord(
            positions = positions,
            expectedInputFeatures = sequencePipeline.inputFeatures,
            orderedPrefixPairsInNativeOrder = orderedPrefixPairsInNativeOrder,
            projectionWeights = projectionWeights,
            activationRecord = activationRecord,
            frameStateRecord = frameStateRecord,
            paddedActivationTail = paddedActivationTail,
            additiveLaneEnabled = additiveLaneEnabled,
            additiveLane = additiveLane,
            tanhEnabled = tanhEnabled
        )
    }

    /**
     * End-to-end preparation for the recovered VSM region activation input:
     * the raw 7+2K backing rows are filtered using the native 31-tap lane
     * operation, the first row is interpolated from frame-state +0x24, then
     * the selected model's half-float phone panel is projected and appended
     * after the native prefix lanes.
     */
    fun buildDenseInputFrameFromNativeVsmBackingRows(
        positions: Int,
        orderedPrefixPairsInNativeOrder: List<S5MegpoidDenseInputLanePair>,
        activationFrameCount: Int,
        activationBackingRows: FloatArray,
        projectionWeights: S5MegpoidPhonePanelHalfProjectionWeights,
        frameStateRecord: ByteArray,
        paddedActivationTail: FloatArray =
            FloatArray(projectionWeights.shape.paddedInputFeatures - projectionWeights.shape.inputFeatures),
        additiveLaneEnabled: Boolean = false,
        additiveLane: FloatArray? = null,
        tanhEnabled: Boolean = false
    ): S5MegpoidDenseInputFrame {
        ownerRuntime.requireOpenForOperatorBundle()
        return S5MegpoidDenseInputFrameBuilder.buildWithNativeVsmBackingRows(
            positions = positions,
            expectedInputFeatures = sequencePipeline.inputFeatures,
            orderedPrefixPairsInNativeOrder = orderedPrefixPairsInNativeOrder,
            projectionWeights = projectionWeights,
            activationFrameCount = activationFrameCount,
            activationBackingRows = activationBackingRows,
            frameStateRecord = frameStateRecord,
            paddedActivationTail = paddedActivationTail,
            additiveLaneEnabled = additiveLaneEnabled,
            additiveLane = additiveLane,
            tanhEnabled = tanhEnabled
        )
    }

    /**
     * Builds the native param[0xd00] >= 2 branch from already populated
     * per-part interleaved payloads. This does not create the opaque native
     * per-part contexts or populate the record payloads; those remain caller
     * responsibilities until their producer is connected.
     */
    fun buildDenseInputFrameFromPartRecords(
        positions: Int,
        orderedPartRecords: List<S5MegpoidInterleavedDenseInputPartRecord>,
        partLaneScaleEnabled: Boolean,
        nativePartLaneScale: Float,
        trailingPrefixPairsInNativeOrder: List<S5MegpoidDenseInputLanePair> = emptyList(),
        phonePanelFeatureWidth: Int,
        phonePanelFeatureMajor: FloatArray
    ): S5MegpoidDenseInputFrame {
        ownerRuntime.requireOpenForOperatorBundle()
        return S5MegpoidDenseInputFrameBuilder.buildFromInterleavedPartRecords(
            positions = positions,
            expectedInputFeatures = sequencePipeline.inputFeatures,
            orderedPartRecords = orderedPartRecords,
            partLaneScaleEnabled = partLaneScaleEnabled,
            nativePartLaneScale = nativePartLaneScale,
            trailingPrefixPairsInNativeOrder = trailingPrefixPairsInNativeOrder,
            phonePanelFeatureWidth = phonePanelFeatureWidth,
            phonePanelFeatureMajor = phonePanelFeatureMajor
        )
    }

    /**
     * Executes one complete, already assembled VTB2 Dense input against this
     * preparation bundle's selected model parameters. Geometry is preflighted
     * before the residual-history state is advanced.
     *
     * The returned tensor is the post-Residual [32][positions] feature output;
     * the separate multipart head / carrier / spectral output path is not run
     * by this graph-only entry point.
     */
    @Synchronized
    fun runDenseInputFrameThroughVtb2(
        inputFrame: S5MegpoidDenseInputFrame,
        epsilon: Float = S5MegpoidResidualBlockShape.DEFAULT_EPSILON,
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel
    ): S5MegpoidSequenceTransitionOutput {
        ownerRuntime.requireOpenForOperatorBundle()
        check(ownerRuntime.runtimeOptions.alternateTransitionEnabled) {
            "The model-selected VTB2 sequence path is not the Alternate branch."
        }
        require(inputFrame.inputFeatures == sequencePipeline.inputFeatures) {
            "Dense input width does not match the selected model's loaded Dense weight tensor."
        }
        require(activeMultipartOutputStage.inputFeatures == 32) {
            "The VTB2 post-Residual tensor must have 32 channels before the active output head."
        }

        val plan = sequencePipeline.buildFrameExecutionPlan(inputFrame.positions)
        val minimumSpectralPositions = ownerRuntime.spectrumOutputShape.complexBinCount
        require(plan.outputPositions >= minimumSpectralPositions &&
            plan.outputPositions % 8 == 0) {
            "The VTB2 output has ${plan.outputPositions} positions; the selected output requires " +
                "at least $minimumSpectralPositions positions aligned to eight."
        }

        val output = sequencePipeline.runDenseInputFrame(
            inputFrame = inputFrame,
            epsilon = epsilon,
            gemm = gemm,
            statistics = statistics
        )
        require(output.channels == activeMultipartOutputStage.inputFeatures &&
            output.positions == plan.outputPositions &&
            output.features.size.toLong() ==
            output.channels.toLong() * output.positions.toLong()) {
            "The executed VTB2 sequence tensor does not match its preflighted model geometry."
        }
        require(output.features.all { it.isFinite() }) {
            "The VTB2 sequence output contains a non-finite feature value."
        }
        return output
    }

    /**
     * Convenience entry point that prepares the native multipart modulation
     * table from the selected VTB2 options and this frame's F0 / theta center.
     * Both frame controls remain mandatory caller inputs; no pitch or phase
     * values are synthesized by this wrapper.
     */
    fun processExplicitPhoneScheduleToPcmWithPitchControls(
        schedule: VsmRenderSchedule,
        phoneDescriptor: S5ApiDefaultPhoneFeatureDescriptor,
        fundamentalFrequencyHz: Float,
        thetaCenterRadians: Float,
        spectralOutputSession: PreparedMegpoidSpectralOutputSession,
        carrierFrame: S5MegpoidCarrierFusionFrameInput? = null,
        epsilon: Float = S5MegpoidResidualBlockShape.DEFAULT_EPSILON,
        eventControlForCategories2To13: Float? = null,
        coordinateKernel: S5MegpoidMultipartCoordinateKernel =
            S5MegpoidMultipartCoordinateKernel.SIMD_SSE_TABLE_TRUNCATION,
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel
    ): S5MegpoidIntegratedInferenceResult {
        ownerRuntime.requireOpenForOperatorBundle()
        val modulation = ownerRuntime.runtimeOptions.buildMultipartOutputModulation(
            positionCount = spectralOutputSession.complexBinCount,
            fundamentalFrequencyHz = fundamentalFrequencyHz,
            thetaCenterRadians = thetaCenterRadians,
            coordinateKernel = coordinateKernel
        )
        return processExplicitPhoneScheduleToPcm(
            schedule = schedule,
            phoneDescriptor = phoneDescriptor,
            modulation = modulation,
            spectralOutputSession = spectralOutputSession,
            carrierFrame = carrierFrame,
            epsilon = epsilon,
            eventControlForCategories2To13 = eventControlForCategories2To13,
            gemm = gemm,
            statistics = statistics
        )
    }

    /**
     * Runs one render schedule using the theta_ctr and F0 pair selected by
     * the native +0xCD6 history ring. This overload is the typed handoff from
     * S5MegpoidNativePitchControlSession to the VTB2 multipart output head.
     *
     * The supplied delayed pair may be taken from the current native pitch
     * frame. It is deliberately not replaced with the B620 +0x3330 complex
     * spectrum, which is a separate per-state transform output.
     */
    fun processExplicitPhoneScheduleToPcmWithPitchControls(
        schedule: VsmRenderSchedule,
        phoneDescriptor: S5ApiDefaultPhoneFeatureDescriptor,
        delayedThetaAndF0: S5MegpoidDelayedThetaCenterFrame,
        spectralOutputSession: PreparedMegpoidSpectralOutputSession,
        carrierFrame: S5MegpoidCarrierFusionFrameInput? = null,
        epsilon: Float = S5MegpoidResidualBlockShape.DEFAULT_EPSILON,
        eventControlForCategories2To13: Float? = null,
        coordinateKernel: S5MegpoidMultipartCoordinateKernel =
            S5MegpoidMultipartCoordinateKernel.SIMD_SSE_TABLE_TRUNCATION,
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel
    ): S5MegpoidIntegratedInferenceResult {
        ownerRuntime.requireOpenForOperatorBundle()
        val modulation = ownerRuntime.runtimeOptions.buildMultipartOutputModulation(
            positionCount = spectralOutputSession.complexBinCount,
            delayedThetaAndF0 = delayedThetaAndF0,
            coordinateKernel = coordinateKernel
        )
        return processExplicitPhoneScheduleToPcm(
            schedule = schedule,
            phoneDescriptor = phoneDescriptor,
            modulation = modulation,
            spectralOutputSession = spectralOutputSession,
            carrierFrame = carrierFrame,
            epsilon = epsilon,
            eventControlForCategories2To13 = eventControlForCategories2To13,
            gemm = gemm,
            statistics = statistics
        )
    }

    /**
     * Convenience bridge from the complete per-frame pitch/phase result.
     *
     * The multipart modulation uses the history-selected theta_ctr/F0 pair
     * from pitchControl. The optional B620 complex spectrum remains a separate
     * result and is not coerced into a scalar modulation control.
     */
    fun processExplicitPhoneScheduleToPcmWithPitchPhaseFrame(
        schedule: VsmRenderSchedule,
        phoneDescriptor: S5ApiDefaultPhoneFeatureDescriptor,
        pitchPhaseFrame: S5MegpoidNativePitchPhasePipelineFrame,
        spectralOutputSession: PreparedMegpoidSpectralOutputSession,
        carrierFrame: S5MegpoidCarrierFusionFrameInput? = null,
        epsilon: Float = S5MegpoidResidualBlockShape.DEFAULT_EPSILON,
        eventControlForCategories2To13: Float? = null,
        coordinateKernel: S5MegpoidMultipartCoordinateKernel =
            S5MegpoidMultipartCoordinateKernel.SIMD_SSE_TABLE_TRUNCATION,
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel
    ): S5MegpoidIntegratedInferenceResult =
        processExplicitPhoneScheduleToPcmWithPitchControls(
            schedule = schedule,
            phoneDescriptor = phoneDescriptor,
            delayedThetaAndF0 = pitchPhaseFrame.pitchControl.delayedThetaAndF0,
            spectralOutputSession = spectralOutputSession,
            carrierFrame = carrierFrame,
            epsilon = epsilon,
            eventControlForCategories2To13 = eventControlForCategories2To13,
            coordinateKernel = coordinateKernel,
            gemm = gemm,
            statistics = statistics
        )

    /**
     * Runs one explicit-phoneme note schedule through the connected active
     * VTB2 path:
     *
     * note schedule -> phone features -> Dense/Temporal/Alternate/Residual
     * -> active 32-to-multipart projection -> complex spectrum modulation
     * -> optional carrier fusion -> inverse FFT / overlap-add PCM.
     *
     * The caller supplies the frame-local modulation and, when enabled by
     * the voicebank, the separate carrier source/history input. This method
     * does not invent F0/theta or carrier values, and does not splice the
     * separate VTMG named-layer or generic nine-stage frame graph into this
     * path without a trace-verified descriptor binding.
     */
    @Synchronized
    fun processExplicitPhoneScheduleToPcm(
        schedule: VsmRenderSchedule,
        phoneDescriptor: S5ApiDefaultPhoneFeatureDescriptor,
        modulation: S5MegpoidMultipartOutputModulation,
        spectralOutputSession: PreparedMegpoidSpectralOutputSession,
        carrierFrame: S5MegpoidCarrierFusionFrameInput? = null,
        epsilon: Float = S5MegpoidResidualBlockShape.DEFAULT_EPSILON,
        eventControlForCategories2To13: Float? = null,
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel
    ): S5MegpoidIntegratedInferenceResult {
        ownerRuntime.requireOpenForOperatorBundle()
        val options = ownerRuntime.runtimeOptions
        check(options.alternateTransitionEnabled) {
            "The model-selected VTB2 sequence path is not the Alternate branch."
        }
        check(options.usesMultiPartOutputHead) {
            "The model-selected output head is not the multipart projection."
        }
        require(activeMultipartOutputStage.inputFeatures == 32 &&
            activeMultipartOutputStage.outputFeatures == options.postResidualHeadFeatureWidth) {
            "The prepared active output projection does not match the model's VTB2 output geometry."
        }

        val expectedSpectrum = ownerRuntime.spectrumOutputShape
        require(spectralOutputSession.fftSize == expectedSpectrum.fftSize &&
            spectralOutputSession.complexBinCount == expectedSpectrum.complexBinCount) {
            "The inverse-FFT session does not match the loaded Megpoid spectrum geometry."
        }
        require(modulation.positionCount == expectedSpectrum.complexBinCount &&
            modulation.partCount == options.paramD00) {
            "The frame modulation does not match the loaded Megpoid spectrum/part geometry."
        }

        // Rebuild the stateless phone-row preparation once as a preflight so
        // an incompatible carrier workspace is rejected before residual
        // history, random streams or the spectral overlap ring are advanced.
        require(schedule.sampleRate == 44_100) {
            "The active AI Megpoid VTB2 sequence path expects the 44.1 kHz VSM schedule."
        }
        val phoneLayout = phoneDescriptor.requireDefaultMode0()
        val preflightAlignment = VsmNotePhoneAligner.alignExplicitPhonemes(schedule)
        require(preflightAlignment.events.isNotEmpty()) {
            "The schedule contains no explicit phone events for Megpoid inference."
        }
        val preflightPhoneRows = VsmAlignedPhoneFeaturePreparer.prepareWithNativeCategoryIndex(
            source = preflightAlignment.events,
            minimumPhoneSeconds = phoneDescriptor.minimumPhoneSecondsAt14,
            maximumPhoneSeconds = phoneDescriptor.maximumPhoneSecondsAt18,
            nativeCategoryIndex = ownerRuntime.modelPackage.nativePhoneCategoryIndex
        )
        require(preflightPhoneRows.isNotEmpty()) {
            "Phone feature preparation removed every event from this schedule."
        }
        val preflightPhoneMatrix = S5ApiDefaultPhoneFeatureMatrixBuilder.build(
            features = preflightPhoneRows,
            layout = phoneLayout
        )
        require(preflightPhoneMatrix.rowWidth == sequencePipeline.inputFeatures) {
            "The phone descriptor width does not match the active Megpoid Dense input."
        }

        // VTB2's active sequence path is event-feature based. The optional
        // +0x30 timed-phone frame map is retained as a separate generic S5API
        // frame-graph input; native binding between that graph and this VTB2
        // sequence head has not been established.
        val sequenceInputPositions = preflightPhoneMatrix.rowCount
        require(sequenceInputPositions >= sequencePipeline.minimumInputPositionsForResidualHistory()) {
            "The phone-event sequence is too short for the active Temporal and residual stages."
        }
        val sequenceFramePlan = sequencePipeline.buildFrameExecutionPlan(sequenceInputPositions)
        val expectedSequencePositions = sequenceFramePlan.outputPositions
        require(expectedSequencePositions >= expectedSpectrum.complexBinCount &&
            expectedSequencePositions % 8 == 0) {
            "The preflighted VTB2 sequence output has $expectedSequencePositions positions; " +
                "the active spectral output requires at least ${expectedSpectrum.complexBinCount} " +
                "positions aligned to eight."
        }

        if (ownerRuntime.carrierFusionEnabled) {
            val carrier = requireNotNull(carrierFrame) {
                "This AI Megpoid model enables carrier fusion; a same-frame carrier input is required."
            }
            require(carrier.workspace.geometry.inputFeatures == 32 &&
                carrier.workspace.geometry.carrierPositions == expectedSequencePositions &&
                carrier.workspace.geometry.spectrumBins == expectedSpectrum.complexBinCount) {
                "Carrier workspace must match the predicted 32-channel sequence and one-sided spectrum geometry."
            }
            require(carrier.activeParameters == null ||
                carrier.activeParameters.inputFeatures == carrier.workspace.geometry.inputFeatures) {
                "Prepared carrier parameters do not match the carrier workspace input width."
            }
        } else {
            require(carrierFrame == null) {
                "Carrier input was supplied but carrier fusion is disabled by this voicebank."
            }
        }

        // The phone session owns the residual pipeline exposed by this bundle.
        val phoneResult = explicitPhoneSequenceSession.process(
            schedule = schedule,
            descriptor = phoneDescriptor,
            epsilon = epsilon,
            gemm = gemm,
            statistics = statistics,
            eventControlForCategories2To13 = eventControlForCategories2To13
        )
        val sequenceOutput = phoneResult.sequenceOutput
        require(sequenceOutput.channels == activeMultipartOutputStage.inputFeatures &&
            sequenceOutput.positions == expectedSequencePositions &&
            sequenceOutput.positions >= expectedSpectrum.complexBinCount &&
            sequenceOutput.positions % 8 == 0 &&
            sequenceOutput.features.size.toLong() ==
            sequenceOutput.channels.toLong() * sequenceOutput.positions.toLong()) {
            "The VTB2 sequence output does not satisfy the active multipart head's [32][alignedPositions] contract."
        }

        val resolvedCarrierFrame = carrierFrame?.let { carrier ->
            val geometry = carrier.workspace.geometry
            require(geometry.carrierPositions == sequenceOutput.positions &&
                geometry.inputFeatures == sequenceOutput.channels &&
                geometry.spectrumBins == expectedSpectrum.complexBinCount) {
                "Carrier frame geometry does not match this VTB2 sequence output frame."
            }
            if (carrier.activeParameters == null && carrierFusionActiveParameters != null) {
                carrier.copy(activeParameters = carrierFusionActiveParameters)
            } else {
                carrier
            }
        }

        val pcm = ownerRuntime.processActiveMultipartSequenceOutputFrameToPcm(
            sequenceOutput = sequenceOutput,
            modulation = modulation,
            spectralOutputSession = spectralOutputSession,
            carrierFrame = resolvedCarrierFrame,
            stage = activeMultipartOutputStage,
            gemm = gemm,
            statistics = statistics
        )
        check(pcm.size == spectralOutputSession.outputSampleCount) {
            "The integrated Megpoid output returned an unexpected PCM block length."
        }
        return S5MegpoidIntegratedInferenceResult(
            phoneSequenceResult = phoneResult,
            pcmSamples = pcm
        )
    }

    /**
     * Reset bundle-owned histories plus any caller-owned output/carrier
     * sessions participating in the just-finished utterance.
     */
    fun resetHistories(
        spectralOutputSession: PreparedMegpoidSpectralOutputSession? = null,
        carrierWorkspace: S5MegpoidCarrierFusionWorkspace? = null,
        carrierSpectrumSession: S5MegpoidCarrierSpectrumSession? = null
    ) {
        ownerRuntime.requireOpenForOperatorBundle()
        explicitPhoneSequenceSession.resetHistory()
        genericFrameSession.resetHistory()
        spectralOutputSession?.reset()
        carrierWorkspace?.resetHistory()
        carrierSpectrumSession?.reset()
    }
}
