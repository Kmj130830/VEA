package com.kmj.vea.engine

/**
 * One frame after the recovered pitch-control path and optional per-state
 * phase-transform stage.
 *
 * Native call order:
 * callback pitch -> clamped cents/F0 -> excitation and raw phase track ->
 * midpoint theta/current-F0 history write -> delayed theta/F0 selection ->
 * multipart theta_ctr/F0 controls; separately, when root +0x1F71 is enabled,
 * per-state FUN_18012B310/FUN_18012B620 phase-spectrum transform.
 *
 * [phaseTransform] is null when +0x1F71 is disabled. The
 * [pitchControl.delayedThetaAndF0] pair is the scalar control consumed by the
 * multipart rotation path; it is not the separate B620 complex spectrum and
 * is not the final VTB2 acoustic spectrum.
 */
data class S5MegpoidNativePitchPhasePipelineFrame(
    val pitchControl: S5MegpoidNativePitchControlFrame,
    val phaseTransform: S5MegpoidNativePerStatePhaseTransformResult?
)

/**
 * Stateful, frame-aligned composition of the recovered pitch-control and
 * per-state transform paths. The +0x1F71 render-state flag is fixed for the
 * lifetime of one utterance, matching the native render-root configuration.
 *
 * The per-state selector remains explicit because its upstream render-root
 * selector has not yet been mapped to editor automation or VSM pitch events.
 */
class S5MegpoidNativePitchPhasePipelineSession(
    private val pitchControlSession: S5MegpoidNativePitchControlSession,
    private val phaseTransformSession: S5MegpoidNativePerStatePhaseTransformSession,
    private val nativePhaseActivationFlags: S5MegpoidNativePhaseTrackActivationFlags? = null
) {
    private var phaseTransformEnabledForUtterance: Boolean? = null

    init {
        require(pitchControlSession.frameSampleCount ==
            phaseTransformSession.configuration.frameSampleCount) {
            "Pitch-control and per-state phase-transform sessions must use the same native frame hop."
        }
    }

    /** Number of pitch/excitation/raw-phase frames consumed in this utterance. */
    val processedFrameCount: Long
        get() = pitchControlSession.processedFrameCount

    /** Number of frames that entered the optional per-state phase-transform path. */
    val processedPhaseTransformFrameCount: Long
        get() = phaseTransformSession.processedFrameCount

    /**
     * Processes one callback pitch frame. The +0x1F71 selector is checked
     * before mutation, and the per-state history coordinates are preflighted
     * before pitch/excitation/raw-phase state advances.
     */
    @Synchronized
    fun processFrame(
        pitchCents: Float,
        phaseHistoryFlagAt1F71: Boolean,
        phaseOverrideFlagAtDb2: Boolean,
        phaseTransformSelector: Int,
        phaseTrackingEnabled: Boolean = true
    ): S5MegpoidNativePitchPhasePipelineFrame {
        nativePhaseActivationFlags?.let { flags ->
            require(flags.phaseHistoryFlagAt1F71 == phaseHistoryFlagAt1F71 &&
                flags.phaseTrackPathEnabled == phaseTrackingEnabled) {
                "Per-frame phase flags must match the selected VTB2 runtime options."
            }
        }
        val configuredMode = phaseTransformEnabledForUtterance
        require(configuredMode == null || configuredMode == phaseHistoryFlagAt1F71) {
            "The native +0x1F71 phase-transform enable flag cannot change within one render session."
        }
        if (phaseHistoryFlagAt1F71) {
            phaseTransformSession.validateNextFrame(phaseTransformSelector)
        }

        val pitchControl = pitchControlSession.processFrame(
            pitchCents = pitchCents,
            phaseHistoryFlagAt1F71 = phaseHistoryFlagAt1F71,
            phaseOverrideFlagAtDb2 = phaseOverrideFlagAtDb2,
            phaseTrackingEnabled = phaseTrackingEnabled
        )
        phaseTransformEnabledForUtterance = phaseHistoryFlagAt1F71

        val phaseTransform = if (phaseHistoryFlagAt1F71) {
            phaseTransformSession.processFrame(
                rawPhaseTrackRadians = pitchControl.rawPhaseTrack.copyPhaseTrackRadians(),
                currentFrequencyHz = pitchControl.fundamentalFrequencyHz,
                selector = phaseTransformSelector
            )
        } else {
            null
        }

        if (phaseHistoryFlagAt1F71) {
            check(phaseTransformSession.processedFrameCount == pitchControlSession.processedFrameCount) {
                "Enabled pitch-control and phase-transform sessions consumed different frame counts."
            }
        } else {
            check(phaseTransformSession.processedFrameCount == 0L) {
                "The disabled phase-transform path unexpectedly retained frame history."
            }
        }
        return S5MegpoidNativePitchPhasePipelineFrame(
            pitchControl = pitchControl,
            phaseTransform = phaseTransform
        )
    }

    /**
     * Processes one frame using activation flags read from this voicebank's
     * VTB2 runtime-options object. Only the independent +0xDB2 selector and
     * B620 lag selector remain render-state inputs.
     */
    @Synchronized
    fun processFrame(
        pitchCents: Float,
        phaseOverrideFlagAtDb2: Boolean,
        phaseTransformSelector: Int
    ): S5MegpoidNativePitchPhasePipelineFrame {
        val flags = requireNotNull(nativePhaseActivationFlags) {
            "This pitch/phase session was not created with VTB2 phase activation options."
        }
        return processFrame(
            pitchCents = pitchCents,
            phaseHistoryFlagAt1F71 = flags.phaseHistoryFlagAt1F71,
            phaseOverrideFlagAtDb2 = phaseOverrideFlagAtDb2,
            phaseTransformSelector = phaseTransformSelector,
            phaseTrackingEnabled = flags.phaseTrackPathEnabled
        )
    }

    /**
     * Processes one render frame using the exact four native phase-track
     * flags copied from VTB2 options into the render root.
     */
    @Synchronized
    fun processFrame(
        pitchCents: Float,
        phaseTrackGate: S5MegpoidNativePhaseTrackGate,
        phaseOverrideFlagAtDb2: Boolean,
        phaseTransformSelector: Int
    ): S5MegpoidNativePitchPhasePipelineFrame =
        processFrame(
            pitchCents = pitchCents,
            phaseHistoryFlagAt1F71 = phaseTrackGate.phaseHistoryFlagAt1F71,
            phaseOverrideFlagAtDb2 = phaseOverrideFlagAtDb2,
            phaseTransformSelector = phaseTransformSelector,
            phaseTrackingEnabled = phaseTrackGate.phaseTrackingEnabled
        )

    /**
     * Processes one VSM-composed Note pitch window through pitch-control and
     * the optional per-state phase transform in absolute frame order.
     *
     * Selectors are supplied per frame because their upstream render-state
     * binding is not inferred from the Note pitch curve. When +0x1F71 is
     * enabled, every phase-history window is preflighted before the first
     * pitch/excitation state is advanced.
     */
    @Synchronized
    internal fun processComposedPitchWindow(
        pitchWindow: VsmComposedNotePitchFrameSnapshot,
        phaseHistoryFlagAt1F71: Boolean,
        phaseOverrideFlagAtDb2: Boolean,
        phaseTransformSelectors: IntArray,
        phaseTrackingEnabled: Boolean = true
    ): List<S5MegpoidNativePitchPhasePipelineFrame> {
        nativePhaseActivationFlags?.let { flags ->
            require(flags.phaseTrackPathEnabled == phaseTrackingEnabled &&
                flags.phaseHistoryFlagAt1F71 == phaseHistoryFlagAt1F71) {
                "Pitch-window phase flags must match the selected VTB2 runtime options."
            }
        }
        require(phaseTransformSelectors.size == pitchWindow.frameCount) {
            "Exactly one native phase selector is required for each composed pitch frame."
        }
        if (phaseHistoryFlagAt1F71) {
            phaseTransformSession.validateNextFrames(phaseTransformSelectors)
        }

        val initialFrameCount = processedFrameCount
        val frames = ArrayList<S5MegpoidNativePitchPhasePipelineFrame>(pitchWindow.frameCount)
        for (frameIndex in 0 until pitchWindow.frameCount) {
            frames += processFrame(
                pitchCents = pitchWindow.frameAt(frameIndex).composedPitchCents,
                phaseHistoryFlagAt1F71 = phaseHistoryFlagAt1F71,
                phaseOverrideFlagAtDb2 = phaseOverrideFlagAtDb2,
                phaseTransformSelector = phaseTransformSelectors[frameIndex],
                phaseTrackingEnabled = phaseTrackingEnabled
            )
        }
        check(processedFrameCount == Math.addExact(initialFrameCount, pitchWindow.frameCount.toLong())) {
            "The composed pitch window did not advance the expected number of native frames."
        }
        return frames
    }

    /**
     * Processes one VSM-composed Note pitch window with phase activation
     * loaded from the selected VTB2 options. It removes two booleans from the
     * call site that must never be guessed independently of that model.
     */
    @Synchronized
    internal fun processComposedPitchWindow(
        pitchWindow: VsmComposedNotePitchFrameSnapshot,
        phaseOverrideFlagAtDb2: Boolean,
        phaseTransformSelectors: IntArray
    ): List<S5MegpoidNativePitchPhasePipelineFrame> {
        val flags = requireNotNull(nativePhaseActivationFlags) {
            "This pitch/phase session was not created with VTB2 phase activation options."
        }
        return processComposedPitchWindow(
            pitchWindow = pitchWindow,
            phaseHistoryFlagAt1F71 = flags.phaseHistoryFlagAt1F71,
            phaseOverrideFlagAtDb2 = phaseOverrideFlagAtDb2,
            phaseTransformSelectors = phaseTransformSelectors,
            phaseTrackingEnabled = flags.phaseTrackPathEnabled
        )
    }

    /**
     * Resets excitation, raw phase, delayed theta/F0 and phase-transform
     * histories together. The +0x1F71 configuration may be selected anew
     * for the next utterance after this boundary.
     */
    @Synchronized
    fun reset(
        excitationInitialPhaseRadians: Float = 0f,
        rawPhaseInitialRadians: Float = 0f,
        initialPreviousFrequencyHz: Float = 0f
    ) {
        require(excitationInitialPhaseRadians.isFinite()) {
            "Initial excitation phase must be finite."
        }
        require(rawPhaseInitialRadians.isFinite()) {
            "Initial raw phase must be finite."
        }
        require(initialPreviousFrequencyHz.isFinite() &&
            initialPreviousFrequencyHz >= 0f) {
            "Initial previous F0 must be finite and non-negative."
        }

        pitchControlSession.reset(
            excitationInitialPhaseRadians = excitationInitialPhaseRadians,
            rawPhaseInitialRadians = rawPhaseInitialRadians,
            initialPreviousFrequencyHz = initialPreviousFrequencyHz
        )
        phaseTransformSession.reset()
        phaseTransformEnabledForUtterance = null
        check(pitchControlSession.processedFrameCount == 0L &&
            phaseTransformSession.processedFrameCount == 0L) {
            "Coordinated pitch/phase reset did not return both sessions to frame zero."
        }
    }
}
