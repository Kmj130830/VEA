package com.kmj.vea.engine

/**
 * One explicitly phonemized note schedule after the AI Megpoid V7 sequence
 * graph. The output is still a feature tensor, not an acoustic spectrum or WAV.
 */
data class PreparedMegpoidExplicitPhoneSequenceResult(
    val alignment: VsmNotePhoneAlignmentResult,
    val phoneFeatureMatrix: S5ApiDefaultPhoneFeatureMatrix,
    val sequenceOutput: S5MegpoidSequenceTransitionOutput,
    /** Events after native break/rest preprocessing; indexes match phoneFeatureMatrix rows. */
    val featureEvents: List<VsmPhoneEvent> = emptyList(),
    /** Optional native +0x30 time/frame map; it is not yet the result of the VTMG stateful operators. */
    val frameAlignment: S5ApiTimedPhoneFrameAlignment? = null
) {
    val fallbackPhoneLabels: List<String>
        get() = alignment.fallbackPhoneLabels

    /**
     * Event feature rows gathered into native frame order when the optional
     * +0x30 timing map was requested. Timing/control arrays remain available
     * separately in [frameAlignment].
     */
    val frameAlignedPhoneFeatureMatrix: S5ApiFrameAlignedPhoneFeatureMatrix? by lazy(
        LazyThreadSafetyMode.PUBLICATION
    ) {
        frameAlignment?.let { alignment ->
            S5ApiFrameAlignedPhoneFeatureMatrixBuilder.build(
                eventFeatures = phoneFeatureMatrix,
                frameAlignment = alignment
            )
        }
    }

    /**
     * Builds the separate FUN_18003ab70 timed-phone frame input:
     * gathered event-feature rows followed by the four native timing controls.
     *
     * This is an input matrix only. It does not execute the stateful VTMG
     * frame graph, consume [sequenceOutput], or produce an acoustic spectrum.
     * The +0x30 frame period and event-control parameter must have been
     * supplied when this result was prepared.
     */
    fun buildNativeTimedFrameInputMatrix(): S5ApiFrameAlignedPhoneFeatureMatrix {
        val timing = checkNotNull(frameAlignment) {
            "Native timed-frame input requires the captured phone descriptor +0x30 frame period."
        }
        require(featureEvents.size == phoneFeatureMatrix.rowCount) {
            "Prepared phone events and event-feature rows must have the same count."
        }
        return S5ApiFrameAlignedPhoneFeatureMatrixBuilder.buildWithNativeTimingControlSuffix(
            eventFeatures = phoneFeatureMatrix,
            frameAlignment = timing
        )
    }

    /**
     * Builds the independent native F0, voicing-gate and Gaussian pitch tracks
     * from the original timed phone events. The pitch helpers perform their
     * own 0x58-event preprocessing, so they intentionally receive
     * [alignment.events], not the separately prepared 0x38 feature rows.
     *
     * The pitch helpers use ceil(end / framePeriod), whereas the timed-phone
     * ownership map uses a truncating frame count. Their lengths are retained
     * independently; callers must use each native consumer's own bounds.
     */
    fun buildFramePitchInputs(
        distributionWidth: Int,
        minimumFrequencyHz: Float,
        maximumFrequencyHz: Float
    ): S5ApiFramePitchInputs {
        val timing = checkNotNull(frameAlignment) {
            "Frame pitch inputs require the captured phone descriptor +0x30 frame period."
        }
        return S5ApiFramePitchInputsBuilder.build(
            sourceEvents = alignment.events,
            framePeriodSeconds = timing.framePeriodSeconds,
            distributionWidth = distributionWidth,
            minimumFrequencyHz = minimumFrequencyHz,
            maximumFrequencyHz = maximumFrequencyHz
        )
    }
}

/**
 * Stateful bridge from VEA's scheduled notes to the model-backed Megpoid
 * Dense -> Temporal -> Alternate -> Residual feature graph.
 *
 * The caller must supply explicit phone labels in each note and the actual
 * mode-0 phone-feature descriptor. This class intentionally does not invent
 * pronunciation, phone timing, or descriptor values. It also stops at the
 * event-level sequence feature tensor: an optional +0x30 timed-frame map is
 * returned as separate metadata when the caller supplies native param_8.
 * That map does not execute FUN_180076080/FUN_180077520 or create the later
 * frame-aligned VTMG features. Megpoid's multipart/carrier output head and
 * final spectrum-to-audio path remain separate stages.
 *
 * Keep one instance for sequential chunks of an utterance. Call resetHistory()
 * when starting a new utterance so the eight residual-block history rings do
 * not retain state from the previous singer phrase.
 */
class PreparedMegpoidExplicitPhoneSequenceSession(
    private val pipeline: S5MegpoidAlternateSequenceTransitionPipeline,
    /**
     * Present for a voicebank-bound Megpoid session. The generic null path
     * remains available to standalone tests/tools that use the compatibility map.
     */
    private val nativeCategoryIndex: S5MegpoidNativePhoneCategoryIndex? = null
) {
    val requiredPhoneFeatureWidth: Int
        get() = pipeline.inputFeatures

    @Synchronized
    fun process(
        schedule: VsmRenderSchedule,
        descriptor: S5ApiDefaultPhoneFeatureDescriptor,
        epsilon: Float = S5MegpoidResidualBlockShape.DEFAULT_EPSILON,
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel,
        eventControlForCategories2To13: Float? = null
    ): PreparedMegpoidExplicitPhoneSequenceResult {
        require(schedule.sampleRate == 44_100) {
            "The current AI Megpoid V7 sequence path expects the recovered 44.1 kHz VSM schedule."
        }

        val layout = descriptor.requireDefaultMode0()
        val alignment = VsmNotePhoneAligner.alignExplicitPhonemes(schedule)
        require(alignment.events.isNotEmpty()) {
            "The schedule contains no timed phone events."
        }

        val alignedFeatures = nativeCategoryIndex?.let { categoryIndex ->
            VsmAlignedPhoneFeaturePreparer.prepareWithNativeCategoryIndex(
                source = alignment.events,
                minimumPhoneSeconds = descriptor.minimumPhoneSecondsAt14,
                maximumPhoneSeconds = descriptor.maximumPhoneSecondsAt18,
                nativeCategoryIndex = categoryIndex
            )
        } ?: VsmAlignedPhoneFeaturePreparer.prepare(
            source = alignment.events,
            minimumPhoneSeconds = descriptor.minimumPhoneSecondsAt14,
            maximumPhoneSeconds = descriptor.maximumPhoneSecondsAt18
        )
        val featureEvents = alignedFeatures.map { it.event }
        val matrix = S5ApiDefaultPhoneFeatureMatrixBuilder.build(
            features = alignedFeatures,
            layout = layout
        )
        val frameAlignment = eventControlForCategories2To13?.let { eventControl ->
            nativeCategoryIndex?.let { categoryIndex ->
                S5ApiTimedPhoneFrameAligner.align(
                    events = featureEvents,
                    descriptor = descriptor,
                    eventControlForCategories2To13 = eventControl,
                    nativeCategoryIndex = categoryIndex
                )
            } ?: S5ApiTimedPhoneFrameAligner.align(
                events = featureEvents,
                descriptor = descriptor,
                eventControlForCategories2To13 = eventControl
            )
        }

        require(matrix.rowCount > 0) {
            "Phone alignment produced an empty feature matrix."
        }
        require(matrix.rowWidth == pipeline.inputFeatures) {
            "The active phone descriptor produces ${matrix.rowWidth} features per phone, " +
                "but the loaded Megpoid Dense tensor requires ${pipeline.inputFeatures}."
        }

        // Native FUN_18003AB70 expands event rows into one row per render
        // frame before the later sequence operators. When the caller supplies
        // the descriptor frame period/control, VTB2 consumes this frame gather,
        // not the much shorter event list.
        val frameAlignedMatrix = frameAlignment?.let { timing ->
            S5ApiFrameAlignedPhoneFeatureMatrixBuilder.build(
                eventFeatures = matrix,
                frameAlignment = timing
            )
        }
        val sequenceInput = frameAlignedMatrix?.toFeatureMajor() ?: matrix.toFeatureMajor()
        val sequenceInputPositions = frameAlignedMatrix?.frameCount ?: matrix.rowCount
        require(sequenceInputPositions >= pipeline.minimumInputPositionsForResidualHistory()) {
            "The timed phone sequence is too short for the Temporal and residual stages."
        }
        val output = pipeline.run(
            input = sequenceInput,
            inputPositions = sequenceInputPositions,
            epsilon = epsilon,
            gemm = gemm,
            statistics = statistics
        )
        return PreparedMegpoidExplicitPhoneSequenceResult(
            alignment = alignment,
            phoneFeatureMatrix = matrix,
            sequenceOutput = output,
            featureEvents = featureEvents,
            frameAlignment = frameAlignment
        )
    }

    @Synchronized
    fun resetHistory() {
        pipeline.resetHistory()
    }
}
