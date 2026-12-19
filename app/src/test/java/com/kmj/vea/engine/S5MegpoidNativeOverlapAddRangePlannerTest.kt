package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeOverlapAddRangePlannerTest {
    @Test
    fun computesTwoOverlappingFramesWithNativeRingSlots() {
        val plans = S5MegpoidNativeOverlapAddRangePlanner.buildPlans(
            frameSampleCount = 256,
            overlapHalfLimit = 256,
            fftSize = 512,
            alignmentOffset = 1,
            overlapFrameCount = 3,
            writeCursorAfterAppend = 5u,
            historyFrameMask = 3u
        )

        assertEquals(2, plans.size)
        assertEquals(
            S5MegpoidNativeOverlapAddRange(
                overlapIndex = 0,
                historyFrameSlot = 0u,
                historySampleStart = 0,
                outputSampleStart = 0,
                sampleCount = 256
            ),
            plans[0]
        )
        assertEquals(
            S5MegpoidNativeOverlapAddRange(
                overlapIndex = 1,
                historyFrameSlot = 3u,
                historySampleStart = 256,
                outputSampleStart = 0,
                sampleCount = 256
            ),
            plans[1]
        )
    }

    @Test
    fun preservesNegativeRelativeHistoryOffsetForCrossSlotOverlap() {
        val plans = S5MegpoidNativeOverlapAddRangePlanner.buildPlans(
            frameSampleCount = 256,
            overlapHalfLimit = 128,
            fftSize = 256,
            alignmentOffset = 2,
            overlapFrameCount = 4,
            writeCursorAfterAppend = 3u,
            historyFrameMask = 3u
        )

        assertEquals(2, plans.size)
        assertEquals(1, plans[0].overlapIndex)
        assertEquals(1u, plans[0].historyFrameSlot)
        assertEquals(-128, plans[0].historySampleStart)
        assertEquals(128, plans[0].outputSampleStart)
        assertEquals(128, plans[0].sampleCount)

        assertEquals(2, plans[1].overlapIndex)
        assertEquals(0u, plans[1].historyFrameSlot)
        assertEquals(128, plans[1].historySampleStart)
        assertEquals(0, plans[1].outputSampleStart)
        assertEquals(128, plans[1].sampleCount)
    }

    @Test
    fun usesUnsignedCursorWrapBeforeApplyingFrameMask() {
        val plans = S5MegpoidNativeOverlapAddRangePlanner.buildPlans(
            frameSampleCount = 256,
            overlapHalfLimit = 256,
            fftSize = 512,
            alignmentOffset = 1,
            overlapFrameCount = 1,
            writeCursorAfterAppend = 0u,
            historyFrameMask = 3u
        )

        assertEquals(1, plans.size)
        assertEquals(3u, plans[0].historyFrameSlot)
    }

    @Test
    fun returnsNoEntriesWhenAllNativeRangesAreEmpty() {
        val plans = S5MegpoidNativeOverlapAddRangePlanner.buildPlans(
            frameSampleCount = 256,
            overlapHalfLimit = 128,
            fftSize = 256,
            alignmentOffset = 2,
            overlapFrameCount = 1,
            writeCursorAfterAppend = 3u,
            historyFrameMask = 3u
        )

        assertEquals(0, plans.size)
    }

    @Test
    fun acceptsSingleFrameRingMaskAndRejectsInvalidGeometry() {
        val single = S5MegpoidNativeOverlapAddRangePlanner.buildPlans(
            frameSampleCount = 256,
            overlapHalfLimit = 256,
            fftSize = 512,
            alignmentOffset = 1,
            overlapFrameCount = 1,
            writeCursorAfterAppend = 4u,
            historyFrameMask = 0u
        )
        assertEquals(1, single.size)
        assertEquals(0u, single[0].historyFrameSlot)

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeOverlapAddRangePlanner.buildPlans(
                frameSampleCount = -1,
                overlapHalfLimit = 256,
                fftSize = 512,
                alignmentOffset = 1,
                overlapFrameCount = 1,
                writeCursorAfterAppend = 4u,
                historyFrameMask = 3u
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeOverlapAddRangePlanner.buildPlans(
                frameSampleCount = 256,
                overlapHalfLimit = 256,
                fftSize = 512,
                alignmentOffset = 1,
                overlapFrameCount = 1,
                writeCursorAfterAppend = 4u,
                historyFrameMask = 2u
            )
        }
    }
}
