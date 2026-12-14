package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidEventPitchTripleFrameTrackBuilderTest {
    @Test
    fun duplicatesAdjustedValueIntoFirstTwoLanesAndCopiesOverrideLane() {
        val adjusted = floatArrayOf(100f, -250f)
        val override = floatArrayOf(-Float.MAX_VALUE, 75f)

        val result = S5MegpoidEventPitchTripleFrameTrackBuilder.build(
            adjustedPrimaryLaneByFrame = adjusted,
            eventOverrideLaneByFrame = override
        )

        assertEquals(6, result.size)
        assertArrayEquals(
            floatArrayOf(
                100f, 100f, -Float.MAX_VALUE,
                -250f, -250f, 75f
            ),
            result,
            0f
        )
    }

    @Test
    fun preservesNonFiniteAndNanPayloadBitsAcrossAllOutputLanes() {
        val adjustedNan = Float.fromBits(0x7FC01234)
        val overrideNan = Float.fromBits(0x7FC05678)
        val result = S5MegpoidEventPitchTripleFrameTrackBuilder.build(
            adjustedPrimaryLaneByFrame = floatArrayOf(adjustedNan),
            eventOverrideLaneByFrame = floatArrayOf(overrideNan)
        )

        assertEquals(0x7FC01234, result[0].toRawBits())
        assertEquals(0x7FC01234, result[1].toRawBits())
        assertEquals(0x7FC05678, result[2].toRawBits())
    }

    @Test
    fun descriptorSnapshotFeedsNativeOverrideTrackIntoThirdLane() {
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
            adjustedPrimaryLaneByFrame = floatArrayOf(10f, 20f, 30f),
            descriptorSnapshot = snapshot,
            eventRecordOffset08Value = 0L,
            eventStartFrameAt18 = 0L
        )

        assertArrayEquals(
            floatArrayOf(
                10f, 10f, 120f,
                20f, 20f, 120f,
                30f, 30f, 240f
            ),
            result,
            0f
        )
    }

    @Test
    fun emptyDescriptorSnapshotPreservesMissingSentinelInThirdLane() {
        val snapshot = S5MegpoidEventFrameOverrideDescriptorSnapshot(ByteArray(0))
        val result = S5MegpoidEventPitchTripleFrameTrackBuilder.buildFromDescriptorSnapshot(
            adjustedPrimaryLaneByFrame = floatArrayOf(11f, 22f),
            descriptorSnapshot = snapshot,
            eventRecordOffset08Value = 0L,
            eventStartFrameAt18 = 0L
        )

        assertArrayEquals(
            floatArrayOf(
                11f, 11f, -Float.MAX_VALUE,
                22f, 22f, -Float.MAX_VALUE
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
    fun rejectsDifferentInputFrameCounts() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidEventPitchTripleFrameTrackBuilder.build(
                adjustedPrimaryLaneByFrame = floatArrayOf(1f, 2f),
                eventOverrideLaneByFrame = floatArrayOf(3f)
            )
        }
    }
}
