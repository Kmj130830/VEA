package com.kmj.vea.engine

import kotlin.math.sin

/**
 * Computes the Section-derived additive pitch lane for one frame.
 *
 * Inputs that depend on event/segment boundary selection are explicit:
 * [rawEdgeCoordinate] is the value before the native "+ 1" and square
 * operation. The exact caller-side boundary producer is being traced
 * separately; this helper does not invent those coordinates.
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
    fun buildFrameContribution(
        section: S5MegpoidSectionSampleDescriptorSnapshot,
        frameIndexWithinSegment: Int,
        segmentFrameCount: Int,
        rawEdgeCoordinate: Float,
        eventScale: Int,
        fadeAccumulator: Float? = null
    ): Float {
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

        val activeFade = fadeAccumulator
        if (activeFade != null) {
            edgeEnvelope = (activeFade * activeFade) * edgeEnvelope
        }

        return (sinePhase + interpolatedSection) *
            section.effectiveAmplitude * edgeEnvelope
    }
}
