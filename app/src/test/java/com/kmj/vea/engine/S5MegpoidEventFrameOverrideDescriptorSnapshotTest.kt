package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidEventFrameOverrideDescriptorSnapshotTest {
    @Test
    fun snapshotOwnsBytesIndependentOfNativeCaptureBufferLifetime() {
        val source = descriptorBytes()
        val snapshot = S5MegpoidEventFrameOverrideDescriptorSnapshot(source)

        source.fill(0)

        assertEquals(2, snapshot.descriptorCount)
        assertEquals(0L, snapshot.decode()[0].frameIndex)
        assertEquals(10f.toRawBits(), snapshot.decode()[0].valueBits)
    }

    @Test
    fun copiedBytesCannotMutateSnapshotStorage() {
        val snapshot = S5MegpoidEventFrameOverrideDescriptorSnapshot(descriptorBytes())
        val exported = snapshot.copyBytes()
        exported.fill(0)

        assertEquals(2L, snapshot.decode()[1].frameIndex)
        assertEquals(20f.toRawBits(), snapshot.decode()[1].valueBits)
    }

    @Test
    fun snapshotBuildsUsingNativeEventFrameBias() {
        val snapshot = S5MegpoidEventFrameOverrideDescriptorSnapshot(descriptorBytes())

        val result = snapshot.buildTrack(
            frameCount = 5,
            eventRecordOffset08Value = 3L,
            eventStartFrameAt18 = 1L
        )

        assertArrayEquals(
            floatArrayOf(10f, 10f, 20f, 20f, DEFAULT_SENTINEL),
            result,
            0f
        )
    }

    @Test
    fun rejectsIncompleteNativeDescriptorRowAtCaptureBoundary() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidEventFrameOverrideDescriptorSnapshot(ByteArray(17))
        }
    }

    private fun descriptorBytes(): ByteArray =
        ByteBuffer.allocate(2 * S5MegpoidEventFrameOverrideTrackBuilder.DESCRIPTOR_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putLong(0L)
            .putInt(10f.toRawBits())
            .putInt(0xDEADBEEF.toInt())
            .putLong(2L)
            .putInt(20f.toRawBits())
            .putInt(0xCAFEBABE.toInt())
            .array()

    private companion object {
        const val DEFAULT_SENTINEL = -Float.MAX_VALUE
    }
}
