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
    fun expandsPiecewiseConstantDirectPitchValuesAndFinalPoint() {
        val snapshot = VsmNoteFrameCurveSnapshot.fromScheduledPitchPoints(
            listOf(
                VsmScheduledPitchPoint(0, 0, 10),
                VsmScheduledPitchPoint(2, 2, 20),
                VsmScheduledPitchPoint(5, 5, 30)
            )
        )

        val frames = snapshot.expandToFrames(
            frameStartIndex = 0,
            frameCount = 6,
            initialValueBits = (-Float.MAX_VALUE).toRawBits(),
            frameIndexForTick = { it.toLong() }
        )

        assertArrayEquals(
            floatArrayOf(10f, 10f, 20f, 20f, 20f, 30f),
            frames,
            0f
        )
    }

    @Test
    fun clipsPreWindowValuesToSlotZeroAndStopsAfterPositiveOverrun() {
        val snapshot = VsmNoteFrameCurveSnapshot.fromScheduledPitchPoints(
            listOf(
                VsmScheduledPitchPoint(0, 0, 11),
                VsmScheduledPitchPoint(2, 2, 22),
                VsmScheduledPitchPoint(5, 5, 33)
            )
        )

        val frames = snapshot.expandToFrames(
            frameStartIndex = 0,
            frameCount = 4,
            initialValueBits = 0x7FC01234,
            frameIndexForTick = { tick ->
                when (tick) {
                    0 -> -2L
                    2 -> 2L
                    else -> 5L
                }
            }
        )

        assertArrayEquals(floatArrayOf(11f, 11f, 22f, 22f), frames, 0f)
    }

    @Test
    fun emptySnapshotRetainsCallerSuppliedNativeFillBits() {
        val fillBits = 0x7FC01234
        val frames = VsmNoteFrameCurveSnapshot(ByteArray(0)).expandToFrames(
            frameStartIndex = 12,
            frameCount = 3,
            initialValueBits = fillBits,
            frameIndexForTick = { it.toLong() }
        )

        assertEquals(fillBits, frames[0].toRawBits())
        assertEquals(fillBits, frames[1].toRawBits())
        assertEquals(fillBits, frames[2].toRawBits())
    }

    @Test
    fun expandsDirectPitchesWithRecoveredVsmTempoAndFrameCoordinates() {
        val snapshot = VsmNoteFrameCurveSnapshot.fromScheduledPitchPoints(
            listOf(
                VsmScheduledPitchPoint(0, 0, 100),
                VsmScheduledPitchPoint(480, 44_100, -250)
            )
        )

        val frames = snapshot.expandNoteToFrames(
            frameStartIndex = 86,
            frameCount = 173,
            tempoMap = VsmTempoMap(),
            frameOriginTick = 0,
            notePositionTick = 0
        )

        assertEquals(100f, frames.first(), 0f)
        assertEquals(-250f, frames.last(), 0f)
        assertEquals(
            VsmNoteFrameCurveSnapshot.NATIVE_FRAME_FILL_SENTINEL_BITS,
            VsmNoteFrameCurveSnapshot(ByteArray(0)).expandToFrames(
                frameStartIndex = 0,
                frameCount = 1,
                frameIndexForTick = { it.toLong() }
            )[0].toRawBits()
        )
    }

    @Test
    fun rejectsDecreasingTickToFrameMapping() {
        val snapshot = VsmNoteFrameCurveSnapshot.fromScheduledPitchPoints(
            listOf(
                VsmScheduledPitchPoint(0, 0, 10),
                VsmScheduledPitchPoint(1, 1, 20)
            )
        )

        assertThrows(IllegalArgumentException::class.java) {
            snapshot.expandToFrames(
                frameStartIndex = 0,
                frameCount = 4,
                initialValueBits = 0,
                frameIndexForTick = { tick -> if (tick == 0) 2L else 1L }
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
