package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiX64FrameStageDescriptorSnapshotTest {
    private fun putLong(bytes: ByteArray, offset: Int, value: Long) {
        ByteBuffer.wrap(bytes, offset, Long.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putLong(value)
    }

    private fun putInt(bytes: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(bytes, offset, Int.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(value)
    }

    @Test
    fun readsOnlyEvidenceBackedStageFieldsAndPreservesOpaqueBytes() {
        val raw = ByteArray(S5ApiX64FrameStageDescriptorLayout.RECORD_SIZE_BYTES) { (it + 1).toByte() }
        putLong(raw, 0x00, 0x1111222233334444L)
        putInt(raw, 0x0c, 1)
        putLong(raw, 0x18, 0x2222333344445555L)
        putLong(raw, 0x20, 0x3333444455556666L)
        putLong(raw, 0x28, 0x4444555566667777L)
        putLong(raw, 0x30, 0x5555666677771111L)

        val snapshot = S5ApiX64FrameStageDescriptorSnapshot(raw)
        raw.fill(0)

        assertEquals(0x1111222233334444L, snapshot.innerOperatorArrayPointerBits)
        assertEquals(1, snapshot.residualEnableFlag)
        assertTrue(snapshot.residualEnabled)
        assertEquals(0x2222333344445555L, snapshot.residualVectorPointerBits)
        assertEquals(0x3333444455556666L, snapshot.intermediateOperatorPointerBits)
        assertEquals(0x4444555566667777L, snapshot.sideInputArrayPointerBits)
        assertEquals(0x5555666677771111L, snapshot.terminalOperatorIndirectionSlotPointerBits)
        assertEquals(0x38, snapshot.copyRawRecord().size)
        assertArrayEquals(byteArrayOf(9, 10, 11, 12), snapshot.copyOpaqueRange(8, 4))
    }

    @Test
    fun zeroResidualFlagRemainsDisabled() {
        val raw = ByteArray(S5ApiX64FrameStageDescriptorLayout.RECORD_SIZE_BYTES)
        putInt(raw, 0x0c, 0)
        val snapshot = S5ApiX64FrameStageDescriptorSnapshot(raw)
        assertEquals(0, snapshot.residualEnableFlag)
        assertFalse(snapshot.residualEnabled)
    }

    @Test
    fun readsSideInputRowStrideAndDataPointerWithoutAssigningOtherSlots() {
        val raw = ByteArray(S5ApiX64FrameStageDescriptorLayout.SIDE_INPUT_RECORD_SIZE_BYTES) { 0x5a }
        putInt(raw, 0x00, 1024)
        putInt(raw, 0x04, 64)
        putInt(raw, 0x08, 1536)
        putLong(raw, 0x10, 0x6666777788889999L)
        val snapshot = S5ApiX64FrameSideInputDescriptorSnapshot(raw)
        raw.fill(0)

        assertEquals(1024, snapshot.featureWidth)
        assertEquals(64, snapshot.rowCount)
        assertEquals(1536, snapshot.rowStrideElements)
        assertEquals(0x6666777788889999L, snapshot.dataPointerBits)
        assertEquals(0x18, snapshot.copyRawRecord().size)
        // +0x00/+0x04/+0x08 are populated; only the +0x0c dword remains opaque.
        assertArrayEquals(ByteArray(4) { 0x5a }, snapshot.copyRawRecord().copyOfRange(0x0c, 0x10))
    }

    @Test
    fun rejectsRecordsWithUnexpectedNativeStride() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiX64FrameStageDescriptorSnapshot(ByteArray(0x37))
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiX64FrameSideInputDescriptorSnapshot(ByteArray(0x19))
        }
    }

    @Test
    fun rejectsOpaqueRangeOutsideRecordBounds() {
        val snapshot = S5ApiX64FrameStageDescriptorSnapshot(ByteArray(0x38))
        assertThrows(IllegalArgumentException::class.java) {
            snapshot.copyOpaqueRange(0x37, 2)
        }
    }
}
