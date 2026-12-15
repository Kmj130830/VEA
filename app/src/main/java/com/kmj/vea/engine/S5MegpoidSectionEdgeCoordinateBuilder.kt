package com.kmj.vea.engine

/**
 * Computes the raw edge coordinate used by VSM's Section contribution loop.
 *
 * The upstream scheduler chooses the segment start and the half-segment
 * divisor. This helper only ports the two native float32 branches.
 */
internal object S5MegpoidSectionEdgeCoordinateBuilder {
    /**
     * [frameIndexWithinSegment] is measured from the selected segment start.
     * The frame at the midpoint belongs to the first-half branch, matching
     * the native strict comparison (midpoint < current frame).
     */
    fun build(
        frameIndexWithinSegment: Int,
        halfSegmentFrameCount: Int,
        firstHalfControl: Float,
        secondHalfControl: Float
    ): Float {
        require(frameIndexWithinSegment >= 0) {
            "The frame index must be relative to or after the segment start."
        }
        require(halfSegmentFrameCount > 0) {
            "The native half-segment divisor must be positive."
        }

        val halfSegmentAsFloat = halfSegmentFrameCount.toFloat()
        return if (frameIndexWithinSegment > halfSegmentFrameCount) {
            val shapedControl = (secondHalfControl + secondHalfControl) - 1.0f
            val distanceAfterMidpoint =
                (frameIndexWithinSegment - halfSegmentFrameCount).toFloat() /
                    halfSegmentAsFloat
            shapedControl * distanceAfterMidpoint
        } else {
            val shapedControl = (firstHalfControl + firstHalfControl) - 1.0f
            val remainingDistance =
                1.0f - frameIndexWithinSegment.toFloat() / halfSegmentAsFloat
            shapedControl * remainingDistance
        }
    }
}
