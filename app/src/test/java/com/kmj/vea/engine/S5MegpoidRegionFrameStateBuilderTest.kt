package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidRegionFrameStateBuilderTest {
    @Test
    fun modeThreeUsesTheSameFrameIndexForAllFourSourceRanges() {
        val base = ByteArray(S5MegpoidRegionFrameStateBuilder.RECORD_BYTES) { 0x55 }
        val source60 = floatArrayOf(-2f, 2f)
        val source90Bits = intArrayOf(0x7fc01234, 0x12345678)
        val sourceA8 = floatArrayOf(5f, -2f)
        val sourceD8Bits = intArrayOf(0x7fc05678, 0x23456789)

        val built = S5MegpoidRegionFrameStateBuilder.build(
            baseRecord = base,
            frameIndex = 1,
            pitchCents = -1049f,
            contextLaneAt60 = source60,
            contextLaneAt90Bits = source90Bits,
            contextLaneAtA8 = sourceA8,
            contextLaneAtD8Bits = sourceD8Bits,
            renderMode = 3
        )
        val buffer = ByteBuffer.wrap(built).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(-1049f, buffer.getFloat(0x08), 0f)
        assertEquals(1f, buffer.getFloat(0x0C), 0f)
        assertEquals(0, buffer.getInt(0x18))
        assertEquals(source90Bits[1], buffer.getInt(0x1C))
        assertEquals(-1f, buffer.getFloat(0x20), 0f)
        assertEquals(sourceD8Bits[1], buffer.getInt(0x24))

        assertArrayEquals(base.copyOfRange(0x10, 0x18), built.copyOfRange(0x10, 0x18))
        assertArrayEquals(base.copyOfRange(0x28, base.size), built.copyOfRange(0x28, built.size))
        assertArrayEquals(ByteArray(base.size) { 0x55 }, base)
    }

    @Test
    fun nonModeThreeWritesZeroForModeGatedLanes() {
        val built = S5MegpoidRegionFrameStateBuilder.build(
            baseRecord = ByteArray(S5MegpoidRegionFrameStateBuilder.RECORD_BYTES),
            frameIndex = 0,
            pitchCents = 0f,
            contextLaneAt60 = floatArrayOf(-0.25f),
            contextLaneAt90Bits = intArrayOf(0x7fc01234),
            contextLaneAtA8 = floatArrayOf(),
            contextLaneAtD8Bits = intArrayOf(),
            renderMode = 2
        )
        val buffer = ByteBuffer.wrap(built).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(-0.25f, buffer.getFloat(0x0C), 0f)
        assertEquals(0x7fc01234, buffer.getInt(0x1C))
        assertEquals(0f, buffer.getFloat(0x20), 0f)
        assertEquals(0, buffer.getInt(0x24))
    }

    @Test
    fun clampMatchesNativeComparisonOrderForBoundsAndNonFiniteInputs() {
        assertEquals(-1f, S5MegpoidRegionFrameStateBuilder.clampModeIndependentLane(-100f), 0f)
        assertEquals(1f, S5MegpoidRegionFrameStateBuilder.clampModeIndependentLane(100f), 0f)
        assertEquals(-1f, S5MegpoidRegionFrameStateBuilder.clampModeIndependentLane(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(1f, S5MegpoidRegionFrameStateBuilder.clampModeIndependentLane(Float.POSITIVE_INFINITY), 0f)
        assertEquals(1f, S5MegpoidRegionFrameStateBuilder.clampModeIndependentLane(Float.NaN), 0f)
        assertEquals(-1f, S5MegpoidRegionFrameStateBuilder.clampModeIndependentLane(-1f), 0f)
        assertEquals(1f, S5MegpoidRegionFrameStateBuilder.clampModeIndependentLane(1f), 0f)
    }

    @Test
    fun normalizationMatchesAsymmetricModeThreeScalesAndNanBranch() {
        assertEquals(1f, S5MegpoidRegionFrameStateBuilder.normalizeMode3Lane(100f), 0f)
        assertEquals(-1f, S5MegpoidRegionFrameStateBuilder.normalizeMode3Lane(-100f), 0f)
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
    fun rejectsInvalidGeometryAndMissingFrameRangeEntries() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidRegionFrameStateBuilder.build(
                baseRecord = ByteArray(0x27),
                frameIndex = 0,
                pitchCents = 0f,
                contextLaneAt60 = floatArrayOf(0f),
                contextLaneAt90Bits = intArrayOf(0),
                contextLaneAtA8 = floatArrayOf(),
                contextLaneAtD8Bits = intArrayOf(),
                renderMode = 0
            )
        }

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidRegionFrameStateBuilder.build(
                baseRecord = ByteArray(0x28),
                frameIndex = 1,
                pitchCents = 0f,
                contextLaneAt60 = floatArrayOf(0f),
                contextLaneAt90Bits = intArrayOf(0),
                contextLaneAtA8 = floatArrayOf(),
                contextLaneAtD8Bits = intArrayOf(),
                renderMode = 0
            )
        }

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidRegionFrameStateBuilder.build(
                baseRecord = ByteArray(0x28),
                frameIndex = 0,
                pitchCents = 0f,
                contextLaneAt60 = floatArrayOf(0f),
                contextLaneAt90Bits = intArrayOf(0),
                contextLaneAtA8 = floatArrayOf(),
                contextLaneAtD8Bits = intArrayOf(),
                renderMode = 3
            )
        }
    }

    @Test
    fun rejectsMissingSourceLaneForCurrentFrame() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidRegionFrameStateBuilder.build(
                baseRecord = ByteArray(0x28),
                frameIndex = 0,
                pitchCents = 0f,
                contextLaneAt60 = floatArrayOf(),
                contextLaneAt90Bits = intArrayOf(),
                contextLaneAtA8 = floatArrayOf(),
                contextLaneAtD8Bits = intArrayOf(),
                renderMode = 0
            )
        }
    }
}
