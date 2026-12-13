package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidRegionFrameStateBuilderTest {
    private fun build(
        frameIndex: Int = 0,
        pitchLane: FloatArray = floatArrayOf(100f),
        pitchOffset: Float = 25f,
        source60: FloatArray = floatArrayOf(-0.25f),
        source90Bits: IntArray = intArrayOf(0x7fc01234),
        sourceA8: FloatArray = floatArrayOf(0f),
        sourceD8Bits: IntArray = intArrayOf(0x7fc05678),
        renderMode: Int = 3,
        base: ByteArray = ByteArray(S5MegpoidRegionFrameStateBuilder.RECORD_BYTES)
    ): ByteArray = S5MegpoidRegionFrameStateBuilder.build(
        baseRecord = base,
        frameIndex = frameIndex,
        perFramePitchContributionCents = pitchLane,
        pitchOffsetCents = pitchOffset,
        contextLaneAt60 = source60,
        contextLaneAt90Bits = source90Bits,
        contextLaneAtA8 = sourceA8,
        contextLaneAtD8Bits = sourceD8Bits,
        renderMode = renderMode
    )

    @Test
    fun buildsPitchAndContextLanesAtTheRecoveredDestinationOffsets() {
        val base = ByteArray(S5MegpoidRegionFrameStateBuilder.RECORD_BYTES) { 0x55 }
        val source60 = floatArrayOf(-2f, 2f)
        val source90Bits = intArrayOf(0x7fc01234, 0x12345678)
        val sourceA8 = floatArrayOf(5f, -2f)
        val sourceD8Bits = intArrayOf(0x7fc05678, 0x23456789)

        val built = build(
            frameIndex = 1,
            pitchLane = floatArrayOf(100f, -1100f),
            pitchOffset = 51f,
            source60 = source60,
            source90Bits = source90Bits,
            sourceA8 = sourceA8,
            sourceD8Bits = sourceD8Bits,
            base = base
        )
        val buffer = ByteBuffer.wrap(built).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(-1049f, buffer.getFloat(0x08), 0f)
        assertEquals(1f, buffer.getFloat(0x0C), 0f)
        assertEquals(0, buffer.getInt(0x18))
        assertEquals(source90Bits[1], buffer.getInt(0x1C))
        assertEquals(-1f, buffer.getFloat(0x20), 0f)
        assertEquals(sourceD8Bits[1], buffer.getInt(0x24))

        assertArrayEquals(base.copyOfRange(0x10, 0x18), built.copyOfRange(0x10, 0x18))
        assertArrayEquals(base.copyOfRange(0x28, base.size), built.copyOfRange(0x28, base.size))
        assertArrayEquals(ByteArray(base.size) { 0x55 }, base)
    }

    @Test
    fun nonModeThreeWritesZeroForModeGatedLanes() {
        val built = build(
            source60 = floatArrayOf(0.5f),
            source90Bits = intArrayOf(0x7fc01234),
            sourceA8 = floatArrayOf(),
            sourceD8Bits = intArrayOf(),
            renderMode = 2
        )
        val buffer = ByteBuffer.wrap(built).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(0.5f, buffer.getFloat(0x0C), 0f)
        assertEquals(0x7fc01234, buffer.getInt(0x1C))
        assertEquals(0f, buffer.getFloat(0x20), 0f)
        assertEquals(0, buffer.getInt(0x24))
    }

    @Test
    fun pitchContributionAndOffsetAreAddedBeforeNativeClamping() {
        assertEquals(
            -6900f,
            S5MegpoidRegionFrameStateBuilder.clampPitchCents(-7000f),
            0f
        )
        assertEquals(
            6200f,
            S5MegpoidRegionFrameStateBuilder.clampPitchCents(7000f),
            0f
        )
        assertEquals(
            -6900f,
            S5MegpoidRegionFrameStateBuilder.clampPitchCents(Float.NaN),
            0f
        )
        assertEquals(
            -6900f,
            S5MegpoidRegionFrameStateBuilder.clampPitchCents(Float.NEGATIVE_INFINITY),
            0f
        )
        assertEquals(
            6200f,
            S5MegpoidRegionFrameStateBuilder.clampPitchCents(Float.POSITIVE_INFINITY),
            0f
        )
    }

    @Test
    fun modeIndependentClampMatchesNativeComparisonOrder() {
        assertEquals(-1f, S5MegpoidRegionFrameStateBuilder.clampModeIndependentLane(-100f), 0f)
        assertEquals(1f, S5MegpoidRegionFrameStateBuilder.clampModeIndependentLane(100f), 0f)
        assertEquals(-1f, S5MegpoidRegionFrameStateBuilder.clampModeIndependentLane(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(1f, S5MegpoidRegionFrameStateBuilder.clampModeIndependentLane(Float.POSITIVE_INFINITY), 0f)
        assertEquals(1f, S5MegpoidRegionFrameStateBuilder.clampModeIndependentLane(Float.NaN), 0f)
    }

    @Test
    fun modeThreeNormalizationMatchesAsymmetricScalesAndNanBranch() {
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
        assertEquals(-1f, S5MegpoidRegionFrameStateBuilder.normalizeMode3Lane(Float.NaN), 0f)
    }

    @Test
    fun rejectsInvalidGeometryAndMissingFrameRangeEntries() {
        assertThrows(IllegalArgumentException::class.java) {
            build(base = ByteArray(0x27))
        }
        assertThrows(IllegalArgumentException::class.java) {
            build(
                frameIndex = 1,
                pitchLane = floatArrayOf(0f),
                source60 = floatArrayOf(0f),
                source90Bits = intArrayOf(0),
                renderMode = 0
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            build(
                renderMode = 3,
                sourceA8 = floatArrayOf(),
                sourceD8Bits = intArrayOf()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            build(
                source60 = floatArrayOf(),
                source90Bits = intArrayOf(),
                renderMode = 0
            )
        }
    }
}
