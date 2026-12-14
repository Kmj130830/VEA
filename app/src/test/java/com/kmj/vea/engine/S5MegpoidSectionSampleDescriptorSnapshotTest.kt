package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class S5MegpoidSectionSampleDescriptorSnapshotTest {
    @Test
    fun interpolatesBetweenAdjacentSamplesUsingNativeFrameCoordinate() {
        val snapshot = S5MegpoidSectionSampleDescriptorSnapshot(
            nativeFlagByte = 1,
            sectionPositionScale = 2,
            effectiveAmplitude = 0.75f,
            sectionSamples = floatArrayOf(0f, 10f, 20f)
        )

        // (1 / 4) * 2 = 0.5, so the interpolation lies halfway
        // between sectionSamples[0] and sectionSamples[1].
        assertEquals(5f, snapshot.interpolateAtSegmentFrame(1, 4), 0f)

        // (3 / 4) * 2 = 1.5, between samples 1 and 2.
        assertEquals(15f, snapshot.interpolateAtSegmentFrame(3, 4), 0f)
    }

    @Test
    fun usesTruncatedIndexAndZeroFractionAtIntegralCoordinates() {
        val snapshot = S5MegpoidSectionSampleDescriptorSnapshot(
            nativeFlagByte = 0,
            sectionPositionScale = 3,
            effectiveAmplitude = 1f,
            sectionSamples = floatArrayOf(-2f, 4f, 9f, 13f)
        )

        // (2 / 3) * 3 = 2 exactly; native truncation selects index 2.
        assertEquals(9f, snapshot.interpolateAtSegmentFrame(2, 3), 0f)
    }

    @Test
    fun ownsTheSourceSamplesAndReturnsOnlyCopies() {
        val source = floatArrayOf(0f, 10f, 20f)
        val snapshot = S5MegpoidSectionSampleDescriptorSnapshot(
            nativeFlagByte = 0x7F,
            sectionPositionScale = 2,
            effectiveAmplitude = 0.5f,
            sectionSamples = source
        )

        source[1] = 100f
        val returnedCopy = snapshot.copySectionSamples()
        returnedCopy[1] = 200f

        assertEquals(10f, snapshot.copySectionSamples()[1], 0f)
        assertEquals(5f, snapshot.interpolateAtSegmentFrame(1, 4), 0f)
        assertEquals(0.5f, snapshot.effectiveAmplitude, 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCoordinatesWithoutAnAdjacentRightHandSample() {
        val snapshot = S5MegpoidSectionSampleDescriptorSnapshot(
            nativeFlagByte = 0,
            sectionPositionScale = 8,
            effectiveAmplitude = 1f,
            sectionSamples = floatArrayOf(1f, 2f, 3f)
        )
        snapshot.interpolateAtSegmentFrame(1, 2)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsFrameIndicesOutsideTheNativeSegment() {
        val snapshot = S5MegpoidSectionSampleDescriptorSnapshot(
            nativeFlagByte = 0,
            sectionPositionScale = 1,
            effectiveAmplitude = 1f,
            sectionSamples = floatArrayOf(1f, 2f)
        )
        snapshot.interpolateAtSegmentFrame(2, 2)
    }
}
