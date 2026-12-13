package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidEventFrameOverrideTrackBuilderTest {
    @Test
    fun emptyDescriptorListLeavesEveryFrameAtNativeMinusFloatMaxSentinel() {
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 4,
            frameBaseOffset = 0,
            descriptors = emptyList()
        )

        assertEquals(0xFF7FFFFF, result[0].toRawBits())
        assertEquals(0xFF7FFFFF, result[1].toRawBits())
        assertEquals(0xFF7FFFFF, result[2].toRawBits())
        assertEquals(0xFF7FFFFF, result[3].toRawBits())
    }

    @Test
    fun adjacentDescriptorsFillHalfOpenIntervalsAndFinalPoint() {
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 6,
            frameBaseOffset = 0,
            descriptors = listOf(
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(0, 10f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(2, 20f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(5, 30f.toRawBits())
            )
        )

        assertArrayEquals(
            floatArrayOf(10f, 10f, 20f, 20f, 20f, 30f),
            result,
            0f
        )
    }

    @Test
    fun negativeTranslatedFramesCollapseIntoSlotZeroThenContinueAtZero() {
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 5,
            frameBaseOffset = 0,
            descriptors = listOf(
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(-2, 11f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(2, 22f.toRawBits())
            )
        )

        assertArrayEquals(
            floatArrayOf(11f, 11f, 22f, DEFAULT_SENTINEL, DEFAULT_SENTINEL),
            result,
            0f
        )
    }

    @Test
    fun negativeBaseOffsetClipsIntervalsAtTheFirstFrame() {
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 5,
            frameBaseOffset = -2,
            descriptors = listOf(
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(0, 4f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(4, 8f.toRawBits())
            )
        )

        assertArrayEquals(
            floatArrayOf(4f, 4f, 8f, DEFAULT_SENTINEL, DEFAULT_SENTINEL),
            result,
            0f
        )
    }

    @Test
    fun positiveOutOfRangeIntermediateIntervalAbortsRemainingWrites() {
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 4,
            frameBaseOffset = 0,
            descriptors = listOf(
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(0, 1f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(2, 2f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(5, 3f.toRawBits())
            )
        )

        assertArrayEquals(floatArrayOf(1f, 1f, 2f, 2f), result, 0f)
    }

    @Test
    fun terminalPointBeyondTheEndIsIgnored() {
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 4,
            frameBaseOffset = 0,
            descriptors = listOf(
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(3, 7f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(8, 9f.toRawBits())
            )
        )

        assertArrayEquals(
            floatArrayOf(DEFAULT_SENTINEL, DEFAULT_SENTINEL, DEFAULT_SENTINEL, 7f),
            result,
            0f
        )
    }

    @Test
    fun descriptorOpaqueWordIsNotUsedAndRawFloatBitsArePreserved() {
        val unusualNanBits = 0x7FC01234
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 2,
            frameBaseOffset = 0,
            descriptors = listOf(
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(
                    frameIndex = 0,
                    valueBits = unusualNanBits,
                    opaqueWordAt0C = 0xDEADBEEF
                ),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(
                    frameIndex = 1,
                    valueBits = 0x3F800000,
                    opaqueWordAt0C = 0xCAFEBABE
                )
            )
        )

        assertEquals(unusualNanBits, result[0].toRawBits())
        assertEquals(0x3F800000, result[1].toRawBits())
    }

    @Test
    fun rejectsInvalidFrameCountAndOffsetOverflow() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidEventFrameOverrideTrackBuilder.build(
                frameCount = 0,
                frameBaseOffset = 0,
                descriptors = emptyList()
            )
        }

        assertThrows(ArithmeticException::class.java) {
            S5MegpoidEventFrameOverrideTrackBuilder.build(
                frameCount = 3,
                frameBaseOffset = Long.MAX_VALUE,
                descriptors = listOf(
                    S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(
                        Long.MAX_VALUE, 0
                    ),
                    S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(
                        Long.MAX_VALUE, 0
                    )
                )
            )
        }
    }

    private companion object {
        const val DEFAULT_SENTINEL = -Float.MAX_VALUE
    }
}
