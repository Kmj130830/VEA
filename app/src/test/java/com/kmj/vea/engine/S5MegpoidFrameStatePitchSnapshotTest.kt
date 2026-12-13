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
        putFloat(raw, 0x08, -1049f)
        putFloat(raw, 0x0C, -0.375f)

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
    fun readsConsumerConfirmedControlLaneFloatViews() {
        val raw = ByteArray(S5MegpoidFrameStatePitchSnapshot.FRAME_STATE_RECORD_BYTES)
        putFloat(raw, 0x08, 0f)
        putFloat(raw, 0x18, 0f)
        putFloat(raw, 0x1C, -0.25f)
        putFloat(raw, 0x20, 0.75f)
        putFloat(raw, 0x24, 0.125f)

        val snapshot = S5MegpoidFrameStatePitchSnapshot(raw)

        assertEquals(0f, snapshot.sideInputBlendWeight18, 0f)
        assertEquals(-0.25f, snapshot.opaqueFloatLane1C, 0f)
        assertEquals(0.75f, snapshot.normalizedLaneValue20, 0f)
        assertEquals(0.125f, snapshot.interpolationOffset24, 0f)
    }

    @Test
    fun convertsRecoveredPitchFieldUsingTheSuppliedMegpoidBounds() {
        val raw = ByteArray(S5MegpoidFrameStatePitchSnapshot.MIN_RECORD_PREFIX_BYTES)
        putFloat(raw, 0x08, -2400f)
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
    fun acceptsSaturationEndpointsAndRejectsInvalidNormalizedLanes() {
        for (lane in listOf(-1.0f, 1.0f)) {
            val raw = ByteArray(S5MegpoidFrameStatePitchSnapshot.CLAMPED_LANE_OFFSET + 4)
            putFloat(raw, 0x08, 0f)
            putFloat(raw, 0x0C, lane)
            assertEquals(lane, S5MegpoidFrameStatePitchSnapshot(raw).clampedLaneValue, 0f)
        }

        val outOfRange = ByteArray(S5MegpoidFrameStatePitchSnapshot.FRAME_STATE_RECORD_BYTES)
        putFloat(outOfRange, 0x08, 0f)
        putFloat(outOfRange, 0x0C, 1.01f)
        putFloat(outOfRange, 0x20, -1.01f)
        val snapshot = S5MegpoidFrameStatePitchSnapshot(outOfRange)
        assertThrows(IllegalArgumentException::class.java) {
            snapshot.clampedLaneValue
        }
        assertThrows(IllegalArgumentException::class.java) {
            snapshot.normalizedLaneValue20
        }

        putFloat(outOfRange, 0x20, Float.NaN)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameStatePitchSnapshot(outOfRange).normalizedLaneValue20
        }
    }

    @Test
    fun rejectsTruncatedPitchAndEachOptionalControlLane() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameStatePitchSnapshot(ByteArray(0x0B))
        }

        val pitchNaN = ByteArray(S5MegpoidFrameStatePitchSnapshot.MIN_RECORD_PREFIX_BYTES)
        putFloat(pitchNaN, 0x08, Float.NaN)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameStatePitchSnapshot(pitchNaN)
        }

        val clampedTruncated = ByteArray(0x0C)
        putFloat(clampedTruncated, 0x08, 0f)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameStatePitchSnapshot(clampedTruncated).clampedLaneValue
        }

        val blendWeightTruncated = ByteArray(0x18)
        putFloat(blendWeightTruncated, 0x08, 0f)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameStatePitchSnapshot(blendWeightTruncated).sideInputBlendWeight18
        }

        val lane1cTruncated = ByteArray(0x1C)
        putFloat(lane1cTruncated, 0x08, 0f)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameStatePitchSnapshot(lane1cTruncated).opaqueFloatLane1C
        }

        val lane20Truncated = ByteArray(0x20)
        putFloat(lane20Truncated, 0x08, 0f)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameStatePitchSnapshot(lane20Truncated).normalizedLaneValue20
        }

        val lane24Truncated = ByteArray(0x24)
        putFloat(lane24Truncated, 0x08, 0f)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameStatePitchSnapshot(lane24Truncated).interpolationOffset24
        }
    }

    @Test
    fun rejectsOpaqueRangesOutsideCapturedBytes() {
        val snapshot = S5MegpoidFrameStatePitchSnapshot(ByteArray(0x0C))
        assertThrows(IllegalArgumentException::class.java) {
            snapshot.copyOpaqueRange(0x0B, 2)
        }
    }

    private fun putFloat(target: ByteArray, offset: Int, value: Float) {
        ByteBuffer.wrap(target, offset, Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(value)
    }
}
