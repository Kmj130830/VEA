package com.kmj.vea.engine

/**
 * Builds the frame-major three-float records returned by VSM's
 * FUN_1801454A0 helper.
 *
 * The output lanes are kept ordinal because their user-facing meanings
 * have not been established:
 * - lane 0: base curve, or the explicit non-sentinel event override;
 * - lane 1: lane 0 plus the Section contribution on sentinel frames only;
 * - lane 2: the original event override word interpreted as float32.
 *
 * The caller supplies the base curve and the already computed Section
 * contribution separately. This class does not fabricate Section metadata,
 * envelopes, interpolation values, or sine phase.
 */
internal object S5MegpoidEventPitchTripleFrameTrackBuilder {
    const val LANE_COUNT = 3
    const val FRAME_STRIDE_BYTES = 0x0C

    /**
     * Reproduces the final native per-frame selection and packing step.
     *
     * [baseCurveLaneByFrame] is the working curve after the helper's earlier
     * curve/section interpolation stages but before param_9 overrides.
     * [middleLaneSectionContributionByFrame] is the already computed
     * additive term for lane 1; it is applied only where param_9 is exactly
     * the native -FLT_MAX sentinel.
     * [eventOverrideLaneByFrame] is the expanded param_9 vector.
     *
     * The native base offset is (param_3 - 0x45) * 100, with the subtraction
     * performed as signed 32-bit integer arithmetic before float conversion.
     */
    fun build(
        baseCurveLaneByFrame: FloatArray,
        middleLaneSectionContributionByFrame: FloatArray,
        eventOverrideLaneByFrame: FloatArray,
        nativeParam3: Int
    ): FloatArray {
        val frameCount = baseCurveLaneByFrame.size
        require(middleLaneSectionContributionByFrame.size == frameCount) {
            "The base curve and Section contribution must have identical frame counts."
        }
        require(eventOverrideLaneByFrame.size == frameCount) {
            "The base curve and event override must have identical frame counts."
        }
        require(frameCount.toLong() * LANE_COUNT <= Int.MAX_VALUE) {
            "Three-lane event pitch output exceeds the Kotlin array limit."
        }

        val nativeBaseOffset = (nativeParam3 - 0x45).toFloat() * 100.0f
        val output = FloatArray(frameCount * LANE_COUNT)
        for (frameIndex in 0 until frameCount) {
            val outputOffset = frameIndex * LANE_COUNT
            val baseCurveValue = baseCurveLaneByFrame[frameIndex]
            val sectionContribution =
                middleLaneSectionContributionByFrame[frameIndex]
            val eventOverride = eventOverrideLaneByFrame[frameIndex]

            if (eventOverride == S5MegpoidEventFrameOverrideTrackBuilder.DEFAULT_SENTINEL) {
                output[outputOffset] = baseCurveValue
                output[outputOffset + 1] = baseCurveValue + sectionContribution
            } else {
                val replacement = eventOverride + nativeBaseOffset
                output[outputOffset] = replacement
                output[outputOffset + 1] = replacement
            }
            output[outputOffset + 2] = eventOverride
        }
        return output
    }

    /**
     * Expands the owned native event descriptors into param_9, then applies
     * the exact final override/sentinel selection before packing the triple.
     *
     * The base curve and Section contribution are upstream results and must
     * be supplied by their own preparation stages.
     */
    fun buildFromDescriptorSnapshot(
        baseCurveLaneByFrame: FloatArray,
        middleLaneSectionContributionByFrame: FloatArray,
        descriptorSnapshot: S5MegpoidEventFrameOverrideDescriptorSnapshot,
        eventRecordOffset08Value: Long,
        eventStartFrameAt18: Long,
        nativeParam3: Int,
        initialValueBits: Int = S5MegpoidEventFrameOverrideTrackBuilder.DEFAULT_SENTINEL_BITS
    ): FloatArray {
        val eventOverrideLane = descriptorSnapshot.buildTrack(
            frameCount = baseCurveLaneByFrame.size,
            eventRecordOffset08Value = eventRecordOffset08Value,
            eventStartFrameAt18 = eventStartFrameAt18,
            initialValueBits = initialValueBits
        )
        return build(
            baseCurveLaneByFrame = baseCurveLaneByFrame,
            middleLaneSectionContributionByFrame = middleLaneSectionContributionByFrame,
            eventOverrideLaneByFrame = eventOverrideLane,
            nativeParam3 = nativeParam3
        )
    }
}
