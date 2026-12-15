package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class S5MegpoidSectionContributionMathTest {
    @Test
    fun rangeAwareBuilderUsesNativeFirstHalfEdgeControl() {
        val section = S5MegpoidSectionSampleDescriptorSnapshot(
            nativeFlagByte = 0,
            sectionPositionScale = 0,
            effectiveAmplitude = 2f,
            sectionSamples = floatArrayOf(0.5f, 0.5f)
        )

        // Frame 2 of range 2..10 is the start; H=(10-2)/2=4.
        // The raw edge is (2*0.75-1)*1 = 0.5.
        val contribution =
            S5MegpoidSectionContributionMath.buildFrameContributionForFrameRange(
                section = section,
                frameIndexWithinInterpolationSegment = 0,
                interpolationSegmentFrameCount = 4,
                frameIndexInPitchTrack = 2,
                pitchTrackFrameCount = 10,
                eventSegmentStartFrame = 2,
                firstHalfControl = 0.75f,
                secondHalfControl = 0.25f,
                eventScale = 64
            )

        assertEquals(2.25f, contribution, 0.000001f)
    }

    @Test
    fun rangeAwareBuilderUsesNativeSecondHalfEdgeControl() {
        val section = S5MegpoidSectionSampleDescriptorSnapshot(
            nativeFlagByte = 0,
            sectionPositionScale = 0,
            effectiveAmplitude = 2f,
            sectionSamples = floatArrayOf(0.5f, 0.5f)
        )

        // Relative frame 5 is one frame past H=4, so raw edge is -0.125.
        // The interpolation phase is independently π/2.
        val contribution =
            S5MegpoidSectionContributionMath.buildFrameContributionForFrameRange(
                section = section,
                frameIndexWithinInterpolationSegment = 1,
                interpolationSegmentFrameCount = 4,
                frameIndexInPitchTrack = 7,
                pitchTrackFrameCount = 10,
                eventSegmentStartFrame = 2,
                firstHalfControl = 0.75f,
                secondHalfControl = 0.25f,
                eventScale = 64
            )

        assertEquals(2.296875f, contribution, 0.000001f)
    }

    @Test
    fun combinesInterpolatedSectionAmplitudeAndSquaredEdgeEnvelope() {
        val section = S5MegpoidSectionSampleDescriptorSnapshot(
            nativeFlagByte = 0,
            sectionPositionScale = 0,
            effectiveAmplitude = 2f,
            sectionSamples = floatArrayOf(0.5f, 0.5f)
        )

        // Frame zero has a zero sine phase. (0.5 + 1)^2 * 64 / 64 = 2.25.
        val contribution = S5MegpoidSectionContributionMath.buildFrameContribution(
            section = section,
            frameIndexWithinSegment = 0,
            segmentFrameCount = 4,
            rawEdgeCoordinate = 0.5f,
            eventScale = 64
        )

        assertEquals(2.25f, contribution, 0.000001f)
    }

    @Test
    fun appliesTheSquaredFadeOnlyWhenTheNativeFadeBranchIsActive() {
        val section = S5MegpoidSectionSampleDescriptorSnapshot(
            nativeFlagByte = 0,
            sectionPositionScale = 0,
            effectiveAmplitude = 2f,
            sectionSamples = floatArrayOf(0.5f, 0.5f)
        )

        val withoutFade = S5MegpoidSectionContributionMath.buildFrameContribution(
            section, 0, 4, 0.5f, 64, null
        )
        val withFade = S5MegpoidSectionContributionMath.buildFrameContribution(
            section, 0, 4, 0.5f, 64, 0.5f
        )

        assertEquals(2.25f, withoutFade, 0.000001f)
        assertEquals(0.5625f, withFade, 0.000001f)
    }

    @Test
    fun includesTheNativeSinePhaseAlongsideTheInterpolatedSectionSample() {
        val section = S5MegpoidSectionSampleDescriptorSnapshot(
            nativeFlagByte = 0,
            sectionPositionScale = 0,
            effectiveAmplitude = 1f,
            sectionSamples = floatArrayOf(0.25f, 0.25f)
        )

        val contribution = S5MegpoidSectionContributionMath.buildFrameContribution(
            section = section,
            frameIndexWithinSegment = 1,
            segmentFrameCount = 4,
            rawEdgeCoordinate = 0f,
            eventScale = 64
        )

        // sin(π/2) + 0.25 = 1.25; edge envelope is exactly one.
        assertEquals(1.25f, contribution, 0.000001f)
    }
}
