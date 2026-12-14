package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidEventFrameOverrideTrackBuilderTest {
    @Test
    fun emptyDescriptorListLeavesEveryFrameAtNativeMinusFloatMaxSentinel() {
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 4,
            frameBaseOffset = 0,
            descriptors = emptyList()
        )

        assertEquals(-8388609, result[0].toRawBits())
        assertEquals(-8388609, result[1].toRawBits())
        assertEquals(-8388609, result[2].toRawBits())
        assertEquals(-8388609, result[3].toRawBits())
    }

    @Test
    fun adjacentDescriptorsFillHalfOpenIntervalsAndFinalPoint() {
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 6,
            frameBaseOffset = 0,
            descriptors = listOf(
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(0, 10f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(2, 20f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(5, 30f.toRawBits())
            )
        )

        assertArrayEquals(
            floatArrayOf(10f, 10f, 20f, 20f, 20f, 30f),
            result,
            0f
        )
    }

    @Test
    fun negativeTranslatedFramesCollapseIntoSlotZeroThenContinueAtZero() {
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 5,
            frameBaseOffset = 0,
            descriptors = listOf(
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(-2, 11f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(2, 22f.toRawBits())
            )
        )

        assertArrayEquals(
            floatArrayOf(11f, 11f, 22f, DEFAULT_SENTINEL, DEFAULT_SENTINEL),
            result,
            0f
        )
    }

    @Test
    fun negativeBaseOffsetClipsIntervalsAtTheFirstFrame() {
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 5,
            frameBaseOffset = -2,
            descriptors = listOf(
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(0, 4f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(4, 8f.toRawBits())
            )
        )

        assertArrayEquals(
            floatArrayOf(4f, 4f, 8f, DEFAULT_SENTINEL, DEFAULT_SENTINEL),
            result,
            0f
        )
    }

    @Test
    fun positiveOutOfRangeIntermediateIntervalAbortsRemainingWrites() {
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 4,
            frameBaseOffset = 0,
            descriptors = listOf(
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(0, 1f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(2, 2f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(5, 3f.toRawBits())
            )
        )

        assertArrayEquals(floatArrayOf(1f, 1f, 2f, 2f), result, 0f)
    }

    @Test
    fun terminalPointBeyondTheEndIsIgnored() {
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 4,
            frameBaseOffset = 0,
            descriptors = listOf(
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(3, 7f.toRawBits()),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(8, 9f.toRawBits())
            )
        )

        assertArrayEquals(
            floatArrayOf(DEFAULT_SENTINEL, DEFAULT_SENTINEL, DEFAULT_SENTINEL, 7f),
            result,
            0f
        )
    }

    @Test
    fun descriptorOpaqueWordIsNotUsedAndRawFloatBitsArePreserved() {
        val unusualNanBits = 0x7FC01234
        val result = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 2,
            frameBaseOffset = 0,
            descriptors = listOf(
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(
                    frameIndex = 0,
                    valueBits = unusualNanBits,
                    opaqueWordAt0C = 0xDEADBEEF.toInt()
                ),
                S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(
                    frameIndex = 1,
                    valueBits = 0x3F800000,
                    opaqueWordAt0C = 0xCAFEBABE.toInt()
                )
            )
        )

        assertEquals(unusualNanBits, result[0].toRawBits())
        assertEquals(0x3F800000, result[1].toRawBits())
    }

    @Test
    fun decoderReadsSignedFrameIndexAndBothWordsFromLittleEndianRows() {
        val bytes = ByteBuffer.allocate(2 * S5MegpoidEventFrameOverrideTrackBuilder.DESCRIPTOR_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putLong(-7L)
            .putInt(0x7FC01234)
            .putInt(0xDEADBEEF.toInt())
            .putLong(0x0102030405060708L)
            .putInt(0xFF7FFFFF.toInt())
            .putInt(0xCAFEBABE.toInt())
            .array()

        val decoded = S5MegpoidEventFrameOverrideTrackBuilder.decodeDescriptors(bytes)

        assertEquals(2, decoded.size)
        assertEquals(-7L, decoded[0].frameIndex)
        assertEquals(0x7FC01234, decoded[0].valueBits)
        assertEquals(0xDEADBEEF.toInt(), decoded[0].opaqueWordAt0C)
        assertEquals(0x0102030405060708L, decoded[1].frameIndex)
        assertEquals(0xFF7FFFFF.toInt(), decoded[1].valueBits)
        assertEquals(0xCAFEBABE.toInt(), decoded[1].opaqueWordAt0C)
    }

    @Test
    fun rawDescriptorPathMatchesTypedDescriptorExpansion() {
        val descriptors = listOf(
            S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(
                frameIndex = 0,
                valueBits = 10f.toRawBits(),
                opaqueWordAt0C = 0xDEADBEEF.toInt()
            ),
            S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(
                frameIndex = 3,
                valueBits = 20f.toRawBits(),
                opaqueWordAt0C = 0xCAFEBABE.toInt()
            )
        )
        val bytes = ByteBuffer.allocate(
            descriptors.size * S5MegpoidEventFrameOverrideTrackBuilder.DESCRIPTOR_BYTES
        ).order(ByteOrder.LITTLE_ENDIAN).apply {
            descriptors.forEach { descriptor ->
                putLong(descriptor.frameIndex)
                putInt(descriptor.valueBits)
                putInt(descriptor.opaqueWordAt0C)
            }
        }.array()

        val fromRaw = S5MegpoidEventFrameOverrideTrackBuilder.buildFromRawDescriptors(
            frameCount = 4,
            frameBaseOffset = 0,
            littleEndianDescriptorBytes = bytes
        )
        val fromTyped = S5MegpoidEventFrameOverrideTrackBuilder.build(
            frameCount = 4,
            frameBaseOffset = 0,
            descriptors = descriptors
        )

        assertArrayEquals(fromTyped, fromRaw, 0f)
    }

    @Test
    fun eventRecordFieldsDeriveTheNativeDescriptorFrameOffset() {
        val bytes = ByteBuffer.allocate(
            3 * S5MegpoidEventFrameOverrideTrackBuilder.DESCRIPTOR_BYTES
        ).order(ByteOrder.LITTLE_ENDIAN).apply {
            putLong(0L)
            putInt(10f.toRawBits())
            putInt(0)
            putLong(2L)
            putInt(20f.toRawBits())
            putInt(0)
            putLong(4L)
            putInt(30f.toRawBits())
            putInt(0)
        }.array()

        // Native event offset: +0x08 - +0x18 = 12 - 10 = +2.
        val result = S5MegpoidEventFrameOverrideTrackBuilder.buildFromEventRecordFields(
            frameCount = 8,
            eventRecordOffset08Value = 12L,
            eventStartFrameAt18 = 10L,
            littleEndianDescriptorBytes = bytes
        )

        assertArrayEquals(
            floatArrayOf(
                DEFAULT_SENTINEL, DEFAULT_SENTINEL,
                10f, 10f, 20f, 20f, 30f, DEFAULT_SENTINEL
            ),
            result,
            0f
        )
    }

    @Test
    fun eventRecordOffsetSubtractionFailsClosedOnSignedOverflow() {
        assertThrows(ArithmeticException::class.java) {
            S5MegpoidEventFrameOverrideTrackBuilder.buildFromEventRecordFields(
                frameCount = 2,
                eventRecordOffset08Value = Long.MIN_VALUE,
                eventStartFrameAt18 = 1L,
                littleEndianDescriptorBytes = ByteArray(0)
            )
        }
    }

    @Test
    fun decoderRejectsPartialDescriptorRows() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidEventFrameOverrideTrackBuilder.decodeDescriptors(ByteArray(15))
        }
    }

    @Test
    fun rejectsInvalidFrameCountAndOffsetOverflow() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidEventFrameOverrideTrackBuilder.build(
                frameCount = 0,
                frameBaseOffset = 0,
                descriptors = emptyList()
            )
        }

        assertThrows(ArithmeticException::class.java) {
            S5MegpoidEventFrameOverrideTrackBuilder.build(
                frameCount = 3,
                frameBaseOffset = Long.MAX_VALUE,
                descriptors = listOf(
                    S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(
                        Long.MAX_VALUE, 0
                    ),
                    S5MegpoidEventFrameOverrideTrackBuilder.Descriptor(
                        Long.MAX_VALUE, 0
                    )
                )
            )
        }
    }

    private companion object {
        const val DEFAULT_SENTINEL = -Float.MAX_VALUE
    }
}
