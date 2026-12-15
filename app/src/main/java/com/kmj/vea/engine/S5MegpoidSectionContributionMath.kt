package com.kmj.vea.engine

import kotlin.math.sin

/**
 * Computes the Section-derived additive pitch lane for one frame.
 *
 * The low-level entry point accepts a raw edge coordinate. The range-aware
 * entry point derives it from the native frame range and the two controls
 * copied from the event row. The interpolation segment and edge half-span
 * are separate native quantities and remain separate parameters.
 */
internal object S5MegpoidSectionContributionMath {
    private const val EDGE_SCALE = 0.015625f
    private const val TWO_PI = 6.283185307179586

    /**
     * Mirrors the normal per-frame term:
     *
     *   (sinf(frame * 2π / period) + interpolatedSection)
     *       * effectiveAmplitude
     *       * ((rawEdge + 1)^2 * eventScale * 1/64)
     *       * optional fadeAccumulator^2
     *
     * A null fade accumulator represents the native branch where the
     * fade multiplier is not active. A non-null value represents the
     * branch where it is squared and applied.
     */
    /**
     * Range-aware form of the native Section contribution calculation.
     *
     * [frameIndexWithinInterpolationSegment] and
     * [interpolationSegmentFrameCount] drive sample interpolation and sine
     * phase. [frameIndexInPitchTrack], [pitchTrackFrameCount], and
     * [eventSegmentStartFrame] independently drive the two-half edge
     * envelope used by the native event helper.
     */
    /**
     * Range-aware Section contribution for the native final-tail fade branch.
     *
     * The fade state applies its square to the edge envelope before its
     * float32 decrement, matching the native per-frame operation order.
     */
    fun buildFrameContributionForFrameRangeWithFadeState(
        section: S5MegpoidSectionSampleDescriptorSnapshot,
        frameIndexWithinInterpolationSegment: Int,
        interpolationSegmentFrameCount: Int,
        frameIndexInPitchTrack: Int,
        pitchTrackFrameCount: Int,
        eventSegmentStartFrame: Int,
        firstHalfControl: Float,
        secondHalfControl: Float,
        eventScale: Int,
        fadeState: S5MegpoidSectionFadeAccumulator
    ): Float {
        val rawEdgeCoordinate = S5MegpoidSectionEdgeCoordinateBuilder.buildForFrame(
            frameIndex = frameIndexInPitchTrack,
            frameCount = pitchTrackFrameCount,
            segmentStartFrame = eventSegmentStartFrame,
            firstHalfControl = firstHalfControl,
            secondHalfControl = secondHalfControl
        )
        return buildFrameContributionWithFadeState(
            section = section,
            frameIndexWithinSegment = frameIndexWithinInterpolationSegment,
            segmentFrameCount = interpolationSegmentFrameCount,
            rawEdgeCoordinate = rawEdgeCoordinate,
            eventScale = eventScale,
            fadeState = fadeState
        )
    }

    fun buildFrameContributionWithFadeState(
        section: S5MegpoidSectionSampleDescriptorSnapshot,
        frameIndexWithinSegment: Int,
        segmentFrameCount: Int,
        rawEdgeCoordinate: Float,
        eventScale: Int,
        fadeState: S5MegpoidSectionFadeAccumulator
    ): Float = buildFrameContributionInternal(
        section = section,
        frameIndexWithinSegment = frameIndexWithinSegment,
        segmentFrameCount = segmentFrameCount,
        rawEdgeCoordinate = rawEdgeCoordinate,
        eventScale = eventScale,
        fadeAccumulator = null,
        fadeState = fadeState
    )

    fun buildFrameContributionForFrameRange(
        section: S5MegpoidSectionSampleDescriptorSnapshot,
        frameIndexWithinInterpolationSegment: Int,
        interpolationSegmentFrameCount: Int,
        frameIndexInPitchTrack: Int,
        pitchTrackFrameCount: Int,
        eventSegmentStartFrame: Int,
        firstHalfControl: Float,
        secondHalfControl: Float,
        eventScale: Int,
        fadeAccumulator: Float? = null
    ): Float {
        val rawEdgeCoordinate = S5MegpoidSectionEdgeCoordinateBuilder.buildForFrame(
            frameIndex = frameIndexInPitchTrack,
            frameCount = pitchTrackFrameCount,
            segmentStartFrame = eventSegmentStartFrame,
            firstHalfControl = firstHalfControl,
            secondHalfControl = secondHalfControl
        )
        return buildFrameContribution(
            section = section,
            frameIndexWithinSegment = frameIndexWithinInterpolationSegment,
            segmentFrameCount = interpolationSegmentFrameCount,
            rawEdgeCoordinate = rawEdgeCoordinate,
            eventScale = eventScale,
            fadeAccumulator = fadeAccumulator
        )
    }

    fun buildFrameContribution(
        section: S5MegpoidSectionSampleDescriptorSnapshot,
        frameIndexWithinSegment: Int,
        segmentFrameCount: Int,
        rawEdgeCoordinate: Float,
        eventScale: Int,
        fadeAccumulator: Float? = null
    ): Float = buildFrameContributionInternal(
        section = section,
        frameIndexWithinSegment = frameIndexWithinSegment,
        segmentFrameCount = segmentFrameCount,
        rawEdgeCoordinate = rawEdgeCoordinate,
        eventScale = eventScale,
        fadeAccumulator = fadeAccumulator,
        fadeState = null
    )

    private fun buildFrameContributionInternal(
        section: S5MegpoidSectionSampleDescriptorSnapshot,
        frameIndexWithinSegment: Int,
        segmentFrameCount: Int,
        rawEdgeCoordinate: Float,
        eventScale: Int,
        fadeAccumulator: Float?,
        fadeState: S5MegpoidSectionFadeAccumulator?
    ): Float {
        require(fadeAccumulator == null || fadeState == null) {
            "Use either the scalar fade input or the stateful native fade, not both."
        }
        val interpolatedSection = section.interpolateAtSegmentFrame(
            frameIndexWithinSegment = frameIndexWithinSegment,
            segmentFrameCount = segmentFrameCount
        )

        // Native stores this same adjusted segment length as a double
        // period, then converts the phase expression to float for sinf.
        val phase = (
            frameIndexWithinSegment.toDouble() * TWO_PI /
                segmentFrameCount.toDouble()
            ).toFloat()
        val sinePhase = sin(phase.toDouble()).toFloat()

        val edgeBase = rawEdgeCoordinate + 1.0f
        var edgeEnvelope = edgeBase * edgeBase
        edgeEnvelope = edgeEnvelope * eventScale.toFloat()
        edgeEnvelope = edgeEnvelope * EDGE_SCALE

        val activeFadeState = fadeState
        if (activeFadeState != null) {
            edgeEnvelope = activeFadeState.applyToEdgeEnvelope(edgeEnvelope)
        } else {
            val activeFade = fadeAccumulator
            if (activeFade != null) {
                edgeEnvelope = (activeFade * activeFade) * edgeEnvelope
            }
        }

        return (sinePhase + interpolatedSection) *
            section.effectiveAmplitude * edgeEnvelope
    }
}
