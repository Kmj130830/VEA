package com.kmj.vea.engine

/**
 * One per-frame pitch/control result shared by excitation, raw phase and the
 * multipart output modulation controls.
 *
 * [delayedThetaAndF0] is the pair selected from the render-root +0xCD6 ring.
 * Its theta lane is the exact delayed `theta_ctr` scalar consumed by the
 * multipart rotation path, and its F0 lane is the corresponding delayed
 * frequency. The separate B620 transform writes a complex spectrum to
 * render-root +0x3330; that buffer is not this scalar pair.
 *
 * This result does not claim that the B310/B620 per-state FFT route has
 * complete vendor numeric parity or is already joined to every VTB2 output
 * branch.
 */
data class S5MegpoidNativePitchControlFrame(
    val clampedPitchCents: Float,
    val fundamentalFrequencyHz: Float,
    val excitation: S5MegpoidNativeExcitationFrameOutput,
    val rawPhaseTrack: S5MegpoidRawThetaCenterFrame,
    val delayedThetaAndF0: S5MegpoidDelayedThetaCenterFrame
)

/**
 * Coordinates the already recovered per-frame pitch consumers. One converted
 * F0 is fanned out to the excitation +0xB8 hop and raw phase-track producer;
 * the independent delayed theta/F0 ring is then updated from the raw phase.
 *
 * [historyDelayFrames] is the render-state root word +0x180 value. It stays an
 * explicit constructor input because it is render-state geometry, not a
 * recovered VTB2 runtime-option field.
 */
class S5MegpoidNativePitchControlSession internal constructor(
    private val excitationSession: S5MegpoidForwardExcitationSession,
    private val phaseTrackAccumulator: S5MegpoidPhaseTrackAccumulator,
    private val thetaHistory: S5MegpoidThetaCenterHistoryBuffer,
    private val pitchBounds: S5MegpoidFramePitchBounds
) {
    /** Number of completed excitation frames in this utterance-local session. */
    val processedFrameCount: Long
        get() = excitationSession.processedFrameCount

    /** Native frame-hop size shared by excitation and raw phase generation. */
    val frameSampleCount: Int
        get() = phaseTrackAccumulator.frameSamples

    /**
     * Processes one callback pitch value. The two ring-selection flags are
     * supplied by the active render state on each frame; they are not inferred
     * from the voicebank tensor tree.
     */
    @Synchronized
    fun processFrame(
        pitchCents: Float,
        phaseHistoryFlagAt1F71: Boolean,
        phaseOverrideFlagAtDb2: Boolean,
        phaseTrackingEnabled: Boolean = true
    ): S5MegpoidNativePitchControlFrame {
        val callbackPitchCents = S5MegpoidRegionFrameStateBuilder.clampPitchCents(pitchCents)
        val currentF0 = S5MegpoidFramePitchConverter.fromPitchCents(
            pitchCents = callbackPitchCents,
            bounds = pitchBounds
        )

        require(phaseTrackingEnabled || !phaseHistoryFlagAt1F71) {
            "Native +0x1F71 enables the phase-track branch and cannot be active while the combined phase-track gate is off."
        }

        // Both native consumers receive the same converted frame F0.
        val excitation = excitationSession.processNativeProviderFrame(currentF0)
        val rawPhase = phaseTrackAccumulator.processFrame(
            currentFrequencyHz = currentF0,
            phaseTrackingEnabled = phaseTrackingEnabled
        )
        val delayed = if (phaseTrackingEnabled) {
            thetaHistory.appendAndSelect(
                rawThetaCenterRadians = rawPhase.rawThetaCenterRadians,
                currentFrequencyHz = currentF0,
                phaseHistoryFlagAt1F71 = phaseHistoryFlagAt1F71,
                phaseOverrideFlagAtDb2 = phaseOverrideFlagAtDb2
            )
        } else {
            thetaHistory.selectWithoutHistory(
                currentFrequencyHz = currentF0,
                phaseHistoryFlagAt1F71 = phaseHistoryFlagAt1F71,
                phaseOverrideFlagAtDb2 = phaseOverrideFlagAtDb2
            )
        }

        return S5MegpoidNativePitchControlFrame(
            clampedPitchCents = callbackPitchCents,
            fundamentalFrequencyHz = currentF0,
            excitation = excitation,
            rawPhaseTrack = rawPhase,
            delayedThetaAndF0 = delayed
        )
    }

    /**
     * Processes one frame using all four Boolean gates copied from the VTB2
     * options into the native render root.
     */
    @Synchronized
    fun processFrame(
        pitchCents: Float,
        phaseTrackGate: S5MegpoidNativePhaseTrackGate,
        phaseOverrideFlagAtDb2: Boolean
    ): S5MegpoidNativePitchControlFrame =
        processFrame(
            pitchCents = pitchCents,
            phaseHistoryFlagAt1F71 = phaseTrackGate.phaseHistoryFlagAt1F71,
            phaseOverrideFlagAtDb2 = phaseOverrideFlagAtDb2,
            phaseTrackingEnabled = phaseTrackGate.phaseTrackingEnabled
        )

    /**
     * Feeds one owned VSM-composed Note pitch window through all recovered
     * per-frame consumers in absolute frame order.
     *
     * The snapshot already contains MIDI baseline + DirectPitches + provider
     * contribution. This method does not perform G2P, event scheduling, the
     * optional golden theta override, or the later per-state phase transform.
     * Render-state selector flags stay explicit and constant for this window.
     */
    @Synchronized
    internal fun processComposedPitchWindow(
        pitchWindow: VsmComposedNotePitchFrameSnapshot,
        phaseHistoryFlagAt1F71: Boolean,
        phaseOverrideFlagAtDb2: Boolean,
        phaseTrackingEnabled: Boolean = true
    ): List<S5MegpoidNativePitchControlFrame> {
        val frames = ArrayList<S5MegpoidNativePitchControlFrame>(pitchWindow.frameCount)
        for (frameIndex in 0 until pitchWindow.frameCount) {
            frames += processFrame(
                pitchCents = pitchWindow.frameAt(frameIndex).composedPitchCents,
                phaseHistoryFlagAt1F71 = phaseHistoryFlagAt1F71,
                phaseOverrideFlagAtDb2 = phaseOverrideFlagAtDb2,
                phaseTrackingEnabled = phaseTrackingEnabled
            )
        }
        return frames
    }

    /** Resets all three stateful consumers at an utterance/render-state boundary. */
    @Synchronized
    fun reset(
        excitationInitialPhaseRadians: Float = 0f,
        rawPhaseInitialRadians: Float = 0f,
        initialPreviousFrequencyHz: Float = 0f
    ) {
        require(rawPhaseInitialRadians.isFinite()) {
            "Initial raw phase must be finite."
        }
        require(initialPreviousFrequencyHz.isFinite() && initialPreviousFrequencyHz >= 0f) {
            "Initial previous F0 must be finite and non-negative."
        }
        excitationSession.reset(initialPhase = excitationInitialPhaseRadians)
        phaseTrackAccumulator.reset(
            initialPhaseRadians = rawPhaseInitialRadians,
            initialPreviousFrequencyHz = initialPreviousFrequencyHz
        )
        thetaHistory.reset()
    }
}
