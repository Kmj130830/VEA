package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidEventPitchTripleFrameTrackBuilderTest {
    @Test
    fun sentinelFramesKeepBaseInLaneZeroAndAddSectionOnlyToLaneOne() {
        val result = S5MegpoidEventPitchTripleFrameTrackBuilder.build(
            baseCurveLaneByFrame = floatArrayOf(10f, 20f, 30f),
            middleLaneSectionContributionByFrame = floatArrayOf(1.5f, 2.5f, 3.5f),
            eventOverrideLaneByFrame = floatArrayOf(
                -Float.MAX_VALUE, 75f, -Float.MAX_VALUE
            ),
            nativeParam3 = 72
        )

        // param_3 = 72 -> (72 - 0x45) * 100 = +300 cents.
        assertArrayEquals(
            floatArrayOf(
                10f, 11.5f, -Float.MAX_VALUE,
                375f, 375f, 75f,
                30f, 33.5f, -Float.MAX_VALUE
            ),
            result,
            0f
        )
    }

    @Test
    fun descriptorSnapshotFeedsOverrideAndNativeParam3IntoFirstTwoLanes() {
        val descriptorBytes = ByteBuffer.allocate(
            2 * S5MegpoidEventFrameOverrideTrackBuilder.DESCRIPTOR_BYTES
        ).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(0L)
            .putInt(120f.toRawBits())
            .putInt(0xDEADBEEF.toInt())
            .putLong(2L)
            .putInt(240f.toRawBits())
            .putInt(0xCAFEBABE.toInt())
            .array()
        val snapshot = S5MegpoidEventFrameOverrideDescriptorSnapshot(descriptorBytes)

        val result = S5MegpoidEventPitchTripleFrameTrackBuilder.buildFromDescriptorSnapshot(
            baseCurveLaneByFrame = floatArrayOf(10f, 20f, 30f),
            middleLaneSectionContributionByFrame = floatArrayOf(4f, 5f, 6f),
            descriptorSnapshot = snapshot,
            eventRecordOffset08Value = 0L,
            eventStartFrameAt18 = 0L,
            nativeParam3 = 72
        )

        // All descriptor-covered frames are non-sentinel. The Section
        // contribution is not applied; each primary lane is override + 300.
        assertArrayEquals(
            floatArrayOf(
                420f, 420f, 120f,
                420f, 420f, 120f,
                540f, 540f, 240f
            ),
            result,
            0f
        )
    }

    @Test
    fun emptyDescriptorSnapshotLeavesSentinelAndUsesSectionContribution() {
        val snapshot = S5MegpoidEventFrameOverrideDescriptorSnapshot(ByteArray(0))
        val result = S5MegpoidEventPitchTripleFrameTrackBuilder.buildFromDescriptorSnapshot(
            baseCurveLaneByFrame = floatArrayOf(11f, 22f),
            middleLaneSectionContributionByFrame = floatArrayOf(0.25f, -0.5f),
            descriptorSnapshot = snapshot,
            eventRecordOffset08Value = 0L,
            eventStartFrameAt18 = 0L,
            nativeParam3 = 69
        )

        assertArrayEquals(
            floatArrayOf(
                11f, 11.25f, -Float.MAX_VALUE,
                22f, 21.5f, -Float.MAX_VALUE
            ),
            result,
            0f
        )
        assertEquals(
            S5MegpoidEventFrameOverrideTrackBuilder.DEFAULT_SENTINEL_BITS,
            result[2].toRawBits()
        )
    }

    @Test
    fun preservesOverrideNanPayloadInThirdLaneAndUsesItAsNonSentinel() {
        val overrideNan = Float.fromBits(0x7FC05678)
        val result = S5MegpoidEventPitchTripleFrameTrackBuilder.build(
            baseCurveLaneByFrame = floatArrayOf(5f),
            middleLaneSectionContributionByFrame = floatArrayOf(3f),
            eventOverrideLaneByFrame = floatArrayOf(overrideNan),
            nativeParam3 = 69
        )

        assertEquals(true, result[0].isNaN())
        assertEquals(true, result[1].isNaN())
        assertEquals(0x7FC05678, result[2].toRawBits())
    }

    @Test
    fun finalSectionFadeFeedsTripleOnlyOnSentinelFrames() {
        val boundaryCursor = S5MegpoidSectionBoundaryCursor(intArrayOf(0, 1))
        val previousSection = boundaryCursor.popLast()!!
        val finalSection = boundaryCursor.popLast()!!

        assertEquals(false, previousSection.isFinalPendingBoundary)
        assertEquals(true, finalSection.isFinalPendingBoundary)
        val fade = finalSection.createTailFadeIfFinal(
            pitchFrameCount = 4,
            sectionStartFrame = 0
        )!!

        val section = S5MegpoidSectionSampleDescriptorSnapshot(
            nativeFlagByte = 0,
            sectionPositionScale = 0,
            effectiveAmplitude = 1.0f,
            sectionSamples = floatArrayOf(0.5f, 0.5f)
        )
        val sectionContribution = FloatArray(4) { frame ->
            S5MegpoidSectionContributionMath.buildFrameContributionForFrameRangeWithFadeState(
                section = section,
                frameIndexWithinInterpolationSegment = frame,
                interpolationSegmentFrameCount = 4,
                frameIndexInPitchTrack = frame,
                pitchTrackFrameCount = 4,
                eventSegmentStartFrame = 0,
                firstHalfControl = 0.5f,
                secondHalfControl = 0.5f,
                eventScale = 64,
                fadeState = fade
            )
        }

        assertEquals(0, fade.remainingFrames)

        val result = S5MegpoidEventPitchTripleFrameTrackBuilder.build(
            baseCurveLaneByFrame = floatArrayOf(10f, 20f, 30f, 40f),
            middleLaneSectionContributionByFrame = sectionContribution,
            eventOverrideLaneByFrame = floatArrayOf(
                -Float.MAX_VALUE, 75f, -Float.MAX_VALUE, 75f
            ),
            nativeParam3 = 72
        )

        assertArrayEquals(
            floatArrayOf(
                10f, 10.5f, -Float.MAX_VALUE,
                375f, 375f, 75f,
                30f, 30.125f, -Float.MAX_VALUE,
                375f, 375f, 75f
            ),
            result,
            0.000001f
        )
    }

    @Test
    fun rejectsMismatchedInputFrameCounts() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidEventPitchTripleFrameTrackBuilder.build(
                baseCurveLaneByFrame = floatArrayOf(1f, 2f),
                middleLaneSectionContributionByFrame = floatArrayOf(3f),
                eventOverrideLaneByFrame = floatArrayOf(4f, 5f),
                nativeParam3 = 69
            )
        }
    }
}
