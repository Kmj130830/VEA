package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftPlanDescriptorBuilderTest {
    @Test
    fun assemblesTheFinal512PointDescriptorPayload() {
        val payload = S5MegpoidNativeFftPlanDescriptorBuilder.build(512)

        assertEquals(512, payload.fftSize)
        assertEquals(0x18, payload.geometry.entrySizeBytes)
        assertEquals(18, payload.geometry.scheduleElementCount)
        assertEquals(256, payload.geometry.floatElementCount)
        assertEquals(128, payload.integerSchedule[0])
        assertEquals(128, payload.integerSchedule[1])
        assertArrayEquals(
            intArrayOf(0, 16, 0, 64, 32, 96),
            payload.integerSchedule.copyOfRange(2, 8)
        )
        assertEquals(256, payload.floatCoefficients.size)
    }

    @Test
    fun leavesPreparedPrefixMarkerAtOneWhenNativeSuffixBranchIsNotEntered() {
        val payload = S5MegpoidNativeFftPlanDescriptorBuilder.build(4)

        assertEquals(1, payload.integerSchedule[0])
        assertEquals(1, payload.integerSchedule[1])
        assertArrayEquals(FloatArray(2), payload.floatCoefficients, 0f)
    }

    @Test
    fun marksSmallSupportedPlanAfterCoefficientSuffixIsPrepared() {
        val payload = S5MegpoidNativeFftPlanDescriptorBuilder.build(8)

        assertEquals(2, payload.integerSchedule[0])
        assertEquals(2, payload.integerSchedule[1])
        assertEquals(4, payload.floatCoefficients.size)
        assertEquals(0.70710677f, payload.floatCoefficients[2], 1e-7f)
    }

    @Test
    fun rejectsNonPositiveFftSizes() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftPlanDescriptorBuilder.build(0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftPlanDescriptorBuilder.build(-16)
        }
    }
}
