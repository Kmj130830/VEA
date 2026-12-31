package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class S5MegpoidNativeFftStageScheduleBuilderTest {
    @Test
    fun writesNativeBaseMetadataForSmallFftSizes() {
        assertArrayEquals(
            intArrayOf(4, 1, 0, 0),
            S5MegpoidNativeFftStageScheduleBuilder.buildIntegerSchedule(16)
        )
        val fft32 = S5MegpoidNativeFftStageScheduleBuilder.buildIntegerSchedule(32)
        assertEquals(8, fft32[0])
        assertEquals(1, fft32[1])
        assertArrayEquals(IntArray(4), fft32.copyOfRange(2, 6))
    }

    @Test
    fun emitsFirstStageOffsetsFor256And512PointPlans() {
        val expected256Prefix = intArrayOf(64, 1, 0, 16, 0, 64, 32, 96)
        val expected512Prefix = intArrayOf(128, 1, 0, 16, 0, 64, 32, 96)

        val fft256 = S5MegpoidNativeFftStageScheduleBuilder.buildIntegerSchedule(256)
        val fft512 = S5MegpoidNativeFftStageScheduleBuilder.buildIntegerSchedule(512)

        assertArrayEquals(expected256Prefix, fft256.copyOfRange(0, expected256Prefix.size))
        assertArrayEquals(expected512Prefix, fft512.copyOfRange(0, expected512Prefix.size))
        assertEquals(13, fft256.size)
        assertEquals(18, fft512.size)
    }

    @Test
    fun emitsThe1024PointSelectorFourOffsetsConsumedByC1c0() {
        val schedule = S5MegpoidNativeFftStageScheduleBuilder.buildIntegerSchedule(1024)

        assertEquals(256, schedule[0])
        assertArrayEquals(
            intArrayOf(0, 256, 128, 384, 64, 320, 192, 448),
            schedule.copyOfRange(8, 16)
        )
    }

    @Test
    fun expandsScheduleOffsetsAtEachQuarterSizeRecursion() {
        val schedule = S5MegpoidNativeFftStageScheduleBuilder.buildIntegerSchedule(4096)

        assertEquals(1024, schedule[0])
        assertEquals(1, schedule[1])
        assertArrayEquals(
            intArrayOf(
                0, 256, 128, 384,
                64, 320, 192, 448
            ),
            schedule.copyOfRange(8, 16)
        )
        assertArrayEquals(
            intArrayOf(
                0, 1024, 512, 1536,
                256, 1280, 768, 1792,
                128, 1152, 640, 1664,
                384, 1408, 896, 1920
            ),
            schedule.copyOfRange(16, 32)
        )
    }
}
