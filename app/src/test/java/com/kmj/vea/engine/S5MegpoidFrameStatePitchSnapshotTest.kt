package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidFrameStatePitchSnapshotTest {
    @Test
    fun readsPitchAndSaturatedLaneWhilePreservingOpaqueBytes() {
        val raw = ByteArray(0x28) { (it + 1).toByte() }
        ByteBuffer.wrap(raw, 0x08, Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(-1049f)
        ByteBuffer.wrap(raw, 0x0C, Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(-0.375f)

        val snapshot = S5MegpoidFrameStatePitchSnapshot(raw)
        raw.fill(0)

        assertEquals(-1049f, snapshot.pitchCents, 0f)
        assertEquals(-0.375f, snapshot.clampedLaneValue, 0f)
        assertEquals(0x28, snapshot.copyRawRecord().size)
        assertArrayEquals(
            byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8),
            snapshot.copyOpaqueRange(0, 8)
        )
    }

    @Test
    fun convertsRecoveredPitchFieldUsingTheSuppliedMegpoidBounds() {
        val raw = ByteArray(S5MegpoidFrameStatePitchSnapshot.MIN_RECORD_PREFIX_BYTES)
        ByteBuffer.wrap(raw, 0x08, Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(-2400f)
        val snapshot = S5MegpoidFrameStatePitchSnapshot(raw)
        val bounds = S5MegpoidFramePitchBounds(
            minimumPitchCents = -1049f,
            maximumPitchCents = 1200f,
            minimumAllowedPitchCents = -3600f,
            maximumAllowedPitchCents = 1200f
        )

        assertEquals(240.05032f, snapshot.fundamentalFrequencyHz(bounds), 1e-3f)
    }

    @Test
    fun acceptsBothSaturationEndpointsAndRejectsInvalidLaneValues() {
        for (lane in listOf(-1.0f, 1.0f)) {
            val raw = ByteArray(S5MegpoidFrameStatePitchSnapshot.CLAMPED_LANE_END_OFFSET)
            ByteBuffer.wrap(raw, 0x08, Float.SIZE_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putFloat(0f)
            ByteBuffer.wrap(raw, 0x0C, Float.SIZE_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putFloat(lane)

            assertEquals(lane, S5MegpoidFrameStatePitchSnapshot(raw).clampedLaneValue, 0f)
        }

        val outOfRange = ByteArray(S5MegpoidFrameStatePitchSnapshot.CLAMPED_LANE_END_OFFSET)
        ByteBuffer.wrap(outOfRange, 0x08, Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(0f)
        ByteBuffer.wrap(outOfRange, 0x0C, Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(1.01f)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameStatePitchSnapshot(outOfRange).clampedLaneValue
        }

        val nonFinite = outOfRange.copyOf()
        ByteBuffer.wrap(nonFinite, 0x0C, Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(Float.NaN)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameStatePitchSnapshot(nonFinite).clampedLaneValue
        }
    }

    @Test
    fun rejectsTruncatedPitchAndLaneFields() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameStatePitchSnapshot(ByteArray(0x0B))
        }

        val pitchNaN = ByteArray(S5MegpoidFrameStatePitchSnapshot.MIN_RECORD_PREFIX_BYTES)
        ByteBuffer.wrap(pitchNaN, 0x08, Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(Float.NaN)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameStatePitchSnapshot(pitchNaN)
        }

        val laneTruncated = ByteArray(S5MegpoidFrameStatePitchSnapshot.MIN_RECORD_PREFIX_BYTES)
        ByteBuffer.wrap(laneTruncated, 0x08, Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(0f)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameStatePitchSnapshot(laneTruncated).clampedLaneValue
        }
    }

    @Test
    fun rejectsOpaqueRangesOutsideCapturedBytes() {
        val snapshot = S5MegpoidFrameStatePitchSnapshot(ByteArray(0x0C))
        assertThrows(IllegalArgumentException::class.java) {
            snapshot.copyOpaqueRange(0x0B, 2)
        }
    }
}
