package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidSectionBoundaryCursorTest {
    @Test
    fun reversesCollectedVectorThenConsumesOriginalAppendOrder() {
        val cursor = S5MegpoidSectionBoundaryCursor(intArrayOf(8, 2, 5))

        val first = cursor.popLast()!!
        assertEquals(8, first.boundaryIndex)
        assertEquals(2, first.pendingBoundaryCount)
        assertFalse(first.isFinalPendingBoundary)

        val second = cursor.popLast()!!
        assertEquals(2, second.boundaryIndex)
        assertEquals(1, second.pendingBoundaryCount)
        assertFalse(second.isFinalPendingBoundary)

        val last = cursor.popLast()!!
        assertEquals(5, last.boundaryIndex)
        assertEquals(0, last.pendingBoundaryCount)
        assertTrue(last.isFinalPendingBoundary)

        assertEquals(0, cursor.pendingBoundaryCount)
        assertNull(cursor.popLast())
    }

    @Test
    fun emptyPreparedVectorHasNoSelectionAndCannotTriggerFade() {
        val cursor = S5MegpoidSectionBoundaryCursor(intArrayOf())
        assertEquals(0, cursor.pendingBoundaryCount)
        assertNull(cursor.popLast())
    }

    @Test
    fun reverseAndPopPreservesDuplicateEntriesWithoutSorting() {
        val cursor = S5MegpoidSectionBoundaryCursor(intArrayOf(4, 1, 4, 3))

        assertEquals(4, cursor.popLast()!!.boundaryIndex)
        assertEquals(1, cursor.popLast()!!.boundaryIndex)
        assertEquals(4, cursor.popLast()!!.boundaryIndex)
        assertEquals(3, cursor.popLast()!!.boundaryIndex)
        assertNull(cursor.popLast())
    }

    @Test
    fun ownsPreparedBoundaryIndices() {
        val source = intArrayOf(1, 4)
        val cursor = S5MegpoidSectionBoundaryCursor(source)
        source[0] = 99
        source[1] = 99

        assertEquals(1, cursor.popLast()!!.boundaryIndex)
        assertEquals(4, cursor.popLast()!!.boundaryIndex)
    }

    @Test
    fun onlyTheFinalSelectionCreatesATailFadeState() {
        val cursor = S5MegpoidSectionBoundaryCursor(intArrayOf(3, 7))
        val penultimate = cursor.popLast()!!
        val final = cursor.popLast()!!

        assertEquals(3, penultimate.boundaryIndex)
        assertEquals(7, final.boundaryIndex)
        assertNull(penultimate.createTailFadeIfFinal(12, 8))
        val fade = final.createTailFadeIfFinal(12, 8)!!

        assertEquals(4, fade.remainingFrames)
    }

    @Test
    fun finalBoundarySelectionFeedsItsFadeIntoSectionContributionMath() {
        val cursor = S5MegpoidSectionBoundaryCursor(intArrayOf(2, 7))
        val earlierSection = cursor.popLast()!!
        val finalSection = cursor.popLast()!!

        assertNull(earlierSection.createTailFadeIfFinal(8, 4))
        val fade = finalSection.createTailFadeIfFinal(
            pitchFrameCount = 8,
            sectionStartFrame = 4
        )!!

        val section = S5MegpoidSectionSampleDescriptorSnapshot(
            nativeFlagByte = 0,
            sectionPositionScale = 0,
            effectiveAmplitude = 1.0f,
            sectionSamples = floatArrayOf(0.5f, 0.5f)
        )
        val contributions = (0 until 4).map { relativeFrame ->
            S5MegpoidSectionContributionMath.buildFrameContributionForFrameRangeWithFadeState(
                section = section,
                frameIndexWithinInterpolationSegment = 0,
                interpolationSegmentFrameCount = 4,
                frameIndexInPitchTrack = 4 + relativeFrame,
                pitchTrackFrameCount = 8,
                eventSegmentStartFrame = 4,
                firstHalfControl = 0.5f,
                secondHalfControl = 0.5f,
                eventScale = 64,
                fadeState = fade
            )
        }

        assertEquals(listOf(0.5f, 0.28125f, 0.125f, 0.03125f), contributions)
        assertEquals(0, fade.remainingFrames)
    }

    @Test(expected = IllegalArgumentException::class)
    fun finalFadeCreationValidatesItsCurrentPitchFrame() {
        val selection = S5MegpoidSectionBoundaryCursor(intArrayOf(1))
            .popLast()!!
        selection.createTailFadeIfFinal(
            pitchFrameCount = 12,
            sectionStartFrame = 12
        )
    }
}
