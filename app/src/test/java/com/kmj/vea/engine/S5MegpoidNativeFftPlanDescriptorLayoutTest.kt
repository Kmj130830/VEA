package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftPlanDescriptorLayoutTest {
    @Test
    fun matchesTheObserved512PointDescriptorGeometry() {
        val layout = S5MegpoidNativeFftPlanDescriptorLayout.forFftSize(512)

        assertEquals(0x18, layout.entrySizeBytes)
        assertEquals(18, layout.scheduleElementCount)
        assertEquals(72, layout.scheduleBufferBytes)
        assertEquals(256, layout.floatElementCount)
        assertEquals(1024, layout.floatBufferBytes)
        assertEquals(0x20, layout.bufferAlignmentBytes)
    }

    @Test
    fun usesNativeTruncationForTheSquareRootScheduleCount() {
        val cases = mapOf(
            4 to Pair(3, 2),
            64 to Pair(7, 32),
            256 to Pair(13, 128),
            1024 to Pair(24, 512)
        )

        for ((fftSize, expected) in cases) {
            val layout = S5MegpoidNativeFftPlanDescriptorLayout.forFftSize(fftSize)
            assertEquals(expected.first, layout.scheduleElementCount)
            assertEquals(expected.second, layout.floatElementCount)
        }
    }

    @Test
    fun exposesDescriptorPointerOffsetsSeparatelyFromOwnedBuffers() {
        assertEquals(0x08, S5MegpoidNativeFftPlanDescriptorLayout.SCHEDULE_BUFFER_POINTER_OFFSET_BYTES)
        assertEquals(0x10, S5MegpoidNativeFftPlanDescriptorLayout.FLOAT_BUFFER_POINTER_OFFSET_BYTES)
    }

    @Test
    fun rejectsNonRadixTwoFftSizes() {
        for (fftSize in listOf(0, -1, 1, 3, 6, 12)) {
            assertThrows(
                "Expected invalid FFT size to be rejected: $fftSize",
                IllegalArgumentException::class.java
            ) {
                S5MegpoidNativeFftPlanDescriptorLayout.forFftSize(fftSize)
            }
        }
    }
}
