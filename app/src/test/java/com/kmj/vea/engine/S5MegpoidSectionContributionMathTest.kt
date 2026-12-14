package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class S5MegpoidSectionContributionMathTest {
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
