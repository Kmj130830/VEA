package com.kmj.vea.engine

/**
 * Packs the three float32 lanes produced by VSM's FUN_1801454A0 helper.
 *
 * The recovered output loop writes:
 * - lane 0: the helper's adjusted scalar value;
 * - lane 1: the same adjusted scalar value;
 * - lane 2: the event override input (including the native -FLT_MAX sentinel).
 *
 * Lane names are intentionally ordinal: the native trace does not establish
 * stable user-facing parameter names for these three outputs.
 */
internal object S5MegpoidEventPitchTripleFrameTrackBuilder {
    const val LANE_COUNT = 3
    const val FRAME_STRIDE_BYTES = 0x0C

    /**
     * Builds frame-major [frame][lane] float32 values from the already
     * adjusted primary lane and the separately prepared event override lane.
     *
     * Both source arrays are copied into the result. Non-finite values and
     * sentinel bit patterns are preserved rather than normalized here.
     */
    fun build(
        adjustedPrimaryLaneByFrame: FloatArray,
        eventOverrideLaneByFrame: FloatArray
    ): FloatArray {
        require(adjustedPrimaryLaneByFrame.size == eventOverrideLaneByFrame.size) {
            "The adjusted and event-override lanes must have identical frame counts."
        }
        require(adjustedPrimaryLaneByFrame.size.toLong() * LANE_COUNT <= Int.MAX_VALUE) {
            "Three-lane event pitch output exceeds the Kotlin array limit."
        }

        val output = FloatArray(adjustedPrimaryLaneByFrame.size * LANE_COUNT)
        for (frameIndex in adjustedPrimaryLaneByFrame.indices) {
            val outputOffset = frameIndex * LANE_COUNT
            val adjustedValue = adjustedPrimaryLaneByFrame[frameIndex]
            output[outputOffset] = adjustedValue
            output[outputOffset + 1] = adjustedValue
            output[outputOffset + 2] = eventOverrideLaneByFrame[frameIndex]
        }
        return output
    }

    /**
     * Feeds an owned event-descriptor snapshot through the already recovered
     * native frame-offset expansion, then packs its result as lane 2.
     *
     * [adjustedPrimaryLaneByFrame] must come from the preceding scalar/section
     * preparation stage; this method deliberately does not fabricate it.
     */
    fun buildFromDescriptorSnapshot(
        adjustedPrimaryLaneByFrame: FloatArray,
        descriptorSnapshot: S5MegpoidEventFrameOverrideDescriptorSnapshot,
        eventRecordOffset08Value: Long,
        eventStartFrameAt18: Long,
        initialValueBits: Int = S5MegpoidEventFrameOverrideTrackBuilder.DEFAULT_SENTINEL_BITS
    ): FloatArray {
        val eventOverrideLane = descriptorSnapshot.buildTrack(
            frameCount = adjustedPrimaryLaneByFrame.size,
            eventRecordOffset08Value = eventRecordOffset08Value,
            eventStartFrameAt18 = eventStartFrameAt18,
            initialValueBits = initialValueBits
        )
        return build(
            adjustedPrimaryLaneByFrame = adjustedPrimaryLaneByFrame,
            eventOverrideLaneByFrame = eventOverrideLane
        )
    }
}
