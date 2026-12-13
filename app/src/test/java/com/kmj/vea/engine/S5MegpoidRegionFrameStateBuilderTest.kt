package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidRegionFrameStateBuilderTest {
    @Test
    fun modeThreeUsesTheSameFrameIndexAndPreservesUnknownRecordBytes() {
        val base = ByteArray(S5MegpoidRegionFrameStateBuilder.RECORD_BYTES) { 0x55 }
        val source1c = floatArrayOf(0.125f, -0.25f)
        val source138 = floatArrayOf(5.0f, -2.0f)
        val source168 = floatArrayOf(0.0f, 0.375f)

        val built = S5MegpoidRegionFrameStateBuilder.build(
            baseRecord = base,
            frameIndex = 1,
            pitchCents = -1049f,
            clampedLaneValue = 0.75f,
            contextLaneAt60 = source1c,
            contextLaneAt138 = source138,
            contextLaneAt168 = source168,
            renderMode = 3
        )
        val buffer = ByteBuffer.wrap(built).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(-1049f, buffer.getFloat(0x08), 0f)
        assertEquals(0.75f, buffer.getFloat(0x0C), 0f)
        assertEquals(0, buffer.getInt(0x18))
        assertEquals(source1c[1].toRawBits(), buffer.getInt(0x1C))
        assertEquals(-1f, buffer.getFloat(0x20), 0f)
        assertEquals(source168[1].toRawBits(), buffer.getInt(0x24))

        assertArrayEquals(
            base.copyOfRange(0x10, 0x18),
            built.copyOfRange(0x10, 0x18)
        )
        assertArrayEquals(
            base.copyOfRange(0x28, base.size),
            built.copyOfRange(0x28, built.size)
        )
        assertArrayEquals(ByteArray(base.size) { 0x55 }, base)
    }

    @Test
    fun nonModeThreeWritesZeroForModeGatedLanesWithoutRequiringThoseSources() {
        val base = ByteArray(S5MegpoidRegionFrameStateBuilder.RECORD_BYTES)
        val built = S5MegpoidRegionFrameStateBuilder.build(
            baseRecord = base,
            frameIndex = 0,
            pitchCents = 0f,
            clampedLaneValue = -1f,
            contextLaneAt60 = floatArrayOf(0.5f),
            contextLaneAt138 = floatArrayOf(),
            contextLaneAt168 = floatArrayOf(),
            renderMode = 2
        )
        val buffer = ByteBuffer.wrap(built).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(0f, buffer.getFloat(0x20), 0f)
        assertEquals(0, buffer.getInt(0x24))
    }

    @Test
    fun normalizationMatchesAsymmetricProducerScalesAndNanBranch() {
        assertEquals(
            1f,
            S5MegpoidRegionFrameStateBuilder.normalizeMode3Lane(100f),
            0f
        )
        assertEquals(
            -1f,
            S5MegpoidRegionFrameStateBuilder.normalizeMode3Lane(-100f),
            0f
        )
        assertEquals(
            1.0f / 1.5079365f,
            S5MegpoidRegionFrameStateBuilder.normalizeMode3Lane(1.0f),
            1e-6f
        )
        assertEquals(
            -0.5f / 1.484375f,
            S5MegpoidRegionFrameStateBuilder.normalizeMode3Lane(-0.5f),
            1e-6f
        )
        assertEquals(
            -1f,
            S5MegpoidRegionFrameStateBuilder.normalizeMode3Lane(Float.NaN),
            0f
        )
    }

    @Test
    fun rejectsInvalidRecordGeometryFrameIndexAndClampedLane() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidRegionFrameStateBuilder.build(
                baseRecord = ByteArray(0x27),
                frameIndex = 0,
                pitchCents = 0f,
                clampedLaneValue = 0f,
                contextLaneAt60 = floatArrayOf(0f),
                contextLaneAt138 = floatArrayOf(),
                contextLaneAt168 = floatArrayOf(),
                renderMode = 0
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidRegionFrameStateBuilder.build(
                baseRecord = ByteArray(0x28),
                frameIndex = 1,
                pitchCents = 0f,
                clampedLaneValue = 0f,
                contextLaneAt60 = floatArrayOf(0f),
                contextLaneAt138 = floatArrayOf(),
                contextLaneAt168 = floatArrayOf(),
                renderMode = 0
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidRegionFrameStateBuilder.build(
                baseRecord = ByteArray(0x28),
                frameIndex = 0,
                pitchCents = 0f,
                clampedLaneValue = 1.01f,
                contextLaneAt60 = floatArrayOf(0f),
                contextLaneAt138 = floatArrayOf(),
                contextLaneAt168 = floatArrayOf(),
                renderMode = 0
            )
        }
    }

    @Test
    fun modeThreeRejectsMissingContextRangeElements() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidRegionFrameStateBuilder.build(
                baseRecord = ByteArray(0x28),
                frameIndex = 0,
                pitchCents = 0f,
                clampedLaneValue = 0f,
                contextLaneAt60 = floatArrayOf(0f),
                contextLaneAt138 = floatArrayOf(),
                contextLaneAt168 = floatArrayOf(0f),
                renderMode = 3
            )
        }
    }
}
