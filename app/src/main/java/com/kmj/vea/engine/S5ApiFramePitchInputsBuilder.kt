package com.kmj.vea.engine

/**
 * The separate frame-indexed inputs prepared together for one S5API frame
 * sequence. Both tracks originate from the same native 0x58 event rows.
 */
data class S5ApiFramePitchInputs(
    val preparedEvents: List<VsmPhoneEvent>,
    val fundamentalFrequencyHzByFrame: FloatArray,
    val gateByFrame: FloatArray,
    val gaussianDistributionByFrame: FloatArray,
    val distributionWidth: Int
) {
    val frameCount: Int
        get() = fundamentalFrequencyHzByFrame.size

    init {
        require(fundamentalFrequencyHzByFrame.size == gateByFrame.size) {
            "Native F0 and gate tracks must share the same frame boundaries."
        }
        require(gaussianDistributionByFrame.size.toLong() ==
            frameCount.toLong() * distributionWidth.toLong()) {
            "Gaussian pitch matrix dimensions do not match the F0 frame count."
        }
        require(distributionWidth > 0)
    }

    /** Gate scalar to pass as pitchTailScale for the selected projected frame. */
    fun pitchTailScaleAt(frameIndex: Int): Float {
        require(frameIndex in gateByFrame.indices)
        return gateByFrame[frameIndex]
    }
}

/**
 * Prepares the coupled F0, 0/1 gate and Gaussian pitch-distribution tracks.
 *
 * The 0x58 event preprocessing is performed once, then the same event list
 * is passed to the separate native F0 and gate builders. This keeps their
 * frame boundaries aligned while preserving their distinct per-event rules.
 */
object S5ApiFramePitchInputsBuilder {
    fun build(
        sourceEvents: List<VsmPhoneEvent>,
        framePeriodSeconds: Float,
        distributionWidth: Int,
        minimumFrequencyHz: Float,
        maximumFrequencyHz: Float
    ): S5ApiFramePitchInputs {
        val preparedEvents =
            VsmPhoneEventPreprocessor.preprocessFrameRenderEvents(sourceEvents)
        require(preparedEvents.isNotEmpty()) {
            "Frame pitch-input preparation requires at least one prepared phone event."
        }

        val f0Track = S5ApiFramePitchTrackBuilder.buildPrepared(
            preparedEvents = preparedEvents,
            framePeriodSeconds = framePeriodSeconds
        )
        val gateTrack = S5ApiFramePitchGateBuilder.buildPrepared(
            preparedEvents = preparedEvents,
            framePeriodSeconds = framePeriodSeconds
        )
        val gaussianMatrix = S5ApiFramePitchDistributionBuilder.buildFrameMajor(
            fundamentalFrequencyHzByFrame = f0Track,
            distributionWidth = distributionWidth,
            minimumFrequencyHz = minimumFrequencyHz,
            maximumFrequencyHz = maximumFrequencyHz
        )

        return S5ApiFramePitchInputs(
            preparedEvents = preparedEvents.toList(),
            fundamentalFrequencyHzByFrame = f0Track,
            gateByFrame = gateTrack,
            gaussianDistributionByFrame = gaussianMatrix,
            distributionWidth = distributionWidth
        )
    }
}
