package com.kmj.vea.engine

/**
 * One frame after the recovered pitch-control and per-state phase stages.
 *
 * The composition follows the observed native order:
 * callback pitch -> clamped cents/F0 -> excitation and raw phase track ->
 * delayed theta/F0 history -> per-state phase-history transform -> spectrum.
 *
 * [phaseTransform] is kept separate from [pitchControl.delayedThetaAndF0]:
 * the delayed raw theta/F0 pair is not relabelled as the transformed
 * phase-state spectrum, and neither output is claimed to be the final
 * multipart theta_ctr or the VTB2 acoustic spectrum.
 */
data class S5MegpoidNativePitchPhasePipelineFrame(
    val pitchControl: S5MegpoidNativePitchControlFrame,
    val phaseTransform: S5MegpoidNativePerStatePhaseTransformResult
)

/**
 * Stateful, frame-aligned composition of two independently recovered
 * renderer paths. Both children are utterance-local and must be reset together.
 *
 * The per-state selector remains explicit because the upstream render-root
 * selector has not yet been mapped to editor automation or VSM pitch events.
 */
class S5MegpoidNativePitchPhasePipelineSession(
    private val pitchControlSession: S5MegpoidNativePitchControlSession,
    private val phaseTransformSession: S5MegpoidNativePerStatePhaseTransformSession
) {
    init {
        require(pitchControlSession.frameSampleCount ==
            phaseTransformSession.configuration.frameSampleCount) {
            "Pitch-control and per-state phase-transform sessions must use the same native frame hop."
        }
        require(pitchControlSession.processedFrameCount ==
            phaseTransformSession.processedFrameCount) {
            "Pitch-control and phase-transform sessions must begin at the same frame boundary."
        }
    }

    /** Number of paired frames consumed since the last coordinated reset. */
    val processedFrameCount: Long
        @Synchronized get() {
            val pitchFrames = pitchControlSession.processedFrameCount
            val phaseFrames = phaseTransformSession.processedFrameCount
            check(pitchFrames == phaseFrames) {
                "Pitch-control and phase-transform frame histories have diverged."
            }
            return pitchFrames
        }

    /**
     * Processes one callback pitch frame and immediately transforms its raw
     * phase track with the same F0. Selector/history arithmetic is preflighted
     * before the pitch-control session advances any of its mutable state.
     */
    @Synchronized
    fun processFrame(
        pitchCents: Float,
        phaseHistoryFlagAt1F71: Boolean,
        phaseOverrideFlagAtDb2: Boolean,
        phaseTransformSelector: Int,
        phaseTrackingEnabled: Boolean = true
    ): S5MegpoidNativePitchPhasePipelineFrame {
        phaseTransformSession.validateNextFrame(phaseTransformSelector)

        val pitchControl = pitchControlSession.processFrame(
            pitchCents = pitchCents,
            phaseHistoryFlagAt1F71 = phaseHistoryFlagAt1F71,
            phaseOverrideFlagAtDb2 = phaseOverrideFlagAtDb2,
            phaseTrackingEnabled = phaseTrackingEnabled
        )
        val phaseTransform = phaseTransformSession.processFrame(
            rawPhaseTrackRadians = pitchControl.rawPhaseTrack.copyPhaseTrackRadians(),
            currentFrequencyHz = pitchControl.fundamentalFrequencyHz,
            selector = phaseTransformSelector
        )

        check(pitchControlSession.processedFrameCount ==
            phaseTransformSession.processedFrameCount) {
            "Pitch-control and phase-transform sessions consumed different frame counts."
        }
        return S5MegpoidNativePitchPhasePipelineFrame(
            pitchControl = pitchControl,
            phaseTransform = phaseTransform
        )
    }

    /** Resets excitation, raw phase, delayed theta/F0 and phase-transform history together. */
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
        check(pitchControlSession.processedFrameCount == 0L &&
            phaseTransformSession.processedFrameCount == 0L) {
            "Coordinated pitch/phase reset did not return both sessions to frame zero."
        }
    }
}
