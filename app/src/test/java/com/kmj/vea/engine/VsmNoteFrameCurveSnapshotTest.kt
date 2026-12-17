package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VsmNoteFrameCurveSnapshotTest {
    @Test
    fun decodesSignedTickOffsetAndFloat32ValueFromLittleEndianRecord() {
        val raw = ByteBuffer.allocate(2 * VsmNoteFrameCurveSnapshot.RECORD_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(120)
            .putFloat(35.5f)
            .putInt(-24)
            .putFloat(-12.25f)
            .array()

        val snapshot = VsmNoteFrameCurveSnapshot(raw)

        assertEquals(2, snapshot.pointCount)
        assertEquals(120, snapshot.pointAt(0).tickOffset)
        assertEquals(35.5f, snapshot.pointAt(0).valueFloat32, 0f)
        assertEquals(-24, snapshot.pointAt(1).tickOffset)
        assertEquals(-12.25f, snapshot.pointAt(1).valueFloat32, 0f)
    }

    @Test
    fun preservesFloatPayloadBitsIncludingSentinelAndNanPayload() {
        val sentinelBits = 0xFF7FFFFF.toInt()
        val nanBits = 0x7FC01234
        val raw = ByteBuffer.allocate(2 * VsmNoteFrameCurveSnapshot.RECORD_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0)
            .putInt(sentinelBits)
            .putInt(480)
            .putInt(nanBits)
            .array()

        val snapshot = VsmNoteFrameCurveSnapshot(raw)

        assertEquals(sentinelBits, snapshot.pointAt(0).valueFloatBits)
        assertEquals(nanBits, snapshot.pointAt(1).valueFloatBits)
        assertEquals(-Float.MAX_VALUE, snapshot.pointAt(0).valueFloat32, 0f)
        assertEquals(true, snapshot.pointAt(1).valueFloat32.isNaN())
    }

    @Test
    fun snapshotOwnsItsInputAndReturnsIndependentCopies() {
        val raw = ByteBuffer.allocate(VsmNoteFrameCurveSnapshot.RECORD_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(96)
            .putFloat(17f)
            .array()
        val snapshot = VsmNoteFrameCurveSnapshot(raw)
        raw.fill(0)

        assertEquals(96, snapshot.pointAt(0).tickOffset)
        assertEquals(17f, snapshot.pointAt(0).valueFloat32, 0f)

        val copied = snapshot.copyRawRecords()
        copied.fill(0)
        assertArrayEquals(
            ByteBuffer.allocate(VsmNoteFrameCurveSnapshot.RECORD_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(96)
                .putFloat(17f)
                .array(),
            snapshot.copyRawRecords()
        )
    }

    @Test
    fun convertsScheduledCentsPointsToNativeDirectPitchRecords() {
        val scheduled = listOf(
            VsmScheduledPitchPoint(tick = 0, absoluteSample = 100, cents = 125),
            VsmScheduledPitchPoint(tick = 240, absoluteSample = 22_150, cents = -320),
            VsmScheduledPitchPoint(tick = 480, absoluteSample = 44_200, cents = 12_800)
        )

        val snapshot = VsmNoteFrameCurveSnapshot.fromScheduledPitchPoints(scheduled)

        assertEquals(3, snapshot.pointCount)
        assertEquals(0, snapshot.pointAt(0).tickOffset)
        assertEquals(125f, snapshot.pointAt(0).valueFloat32, 0f)
        assertEquals(240, snapshot.pointAt(1).tickOffset)
        assertEquals(-320f, snapshot.pointAt(1).valueFloat32, 0f)
        assertEquals(480, snapshot.pointAt(2).tickOffset)
        assertEquals(12_800f, snapshot.pointAt(2).valueFloat32, 0f)
    }

    @Test
    fun rejectsOutOfRangeValuesAndUnorderedTicksBeforeEncoding() {
        assertThrows(IllegalArgumentException::class.java) {
            VsmNoteFrameCurveSnapshot.fromScheduledPitchPoints(
                listOf(VsmScheduledPitchPoint(0, 0, 12_801))
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VsmNoteFrameCurveSnapshot.fromScheduledPitchPoints(
                listOf(
                    VsmScheduledPitchPoint(240, 1, 100),
                    VsmScheduledPitchPoint(120, 2, 200)
                )
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VsmNoteFrameCurveSnapshot.fromScheduledPitchPoints(
                listOf(
                    VsmScheduledPitchPoint(120, 1, 100),
                    VsmScheduledPitchPoint(120, 2, 200)
                )
            )
        }
    }

    @Test
    fun rejectsPartialEightByteRecords() {
        assertThrows(IllegalArgumentException::class.java) {
            VsmNoteFrameCurveSnapshot(ByteArray(7))
        }
    }
}
