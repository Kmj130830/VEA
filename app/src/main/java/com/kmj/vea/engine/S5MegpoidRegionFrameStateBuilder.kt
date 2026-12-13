package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Portable writer for the frame-state lanes whose producer behavior has
 * been recovered from VSM::S5Renderer::renderAsyncRegion.
 *
 * The supplied context arrays are owned snapshots of the frame-indexed
 * source ranges in the outer S5RendererContext value:
 * +0x60 (clamped lane), +0x90 (raw word lane), +0xA8 (mode-3 normalized
 * lane), and +0xD8 (mode-3 raw word lane). This class never stores native
 * pointers or assumes an STL container layout.
 */
internal object S5MegpoidRegionFrameStateBuilder {
    /**
     * Copies one callback frame into [baseRecord], replacing only fields
     * with a recovered writer contract.
     *
     * +0x0C clamps the context +0x60 float to [-1,1].
     * +0x1C copies the context +0x90 32-bit word unchanged.
     * +0x20 normalizes the context +0xA8 float only in mode 3.
     * +0x24 copies the context +0xD8 32-bit word only in mode 3.
     */
    fun build(
        baseRecord: ByteArray,
        frameIndex: Int,
        pitchCents: Float,
        contextLaneAt60: FloatArray,
        contextLaneAt90Bits: IntArray,
        contextLaneAtA8: FloatArray,
        contextLaneAtD8Bits: IntArray,
        renderMode: Int
    ): ByteArray {
        require(baseRecord.size >= RECORD_BYTES) {
            "Base frame-state record must contain at least 0x28 bytes."
        }
        require(frameIndex >= 0) {
            "Frame index must be non-negative."
        }
        require(pitchCents.isFinite()) {
            "Frame-state pitch cents must be finite."
        }
        require(frameIndex < contextLaneAt60.size) {
            "S5RendererContext +0x60 lane does not contain the requested frame."
        }
        require(frameIndex < contextLaneAt90Bits.size) {
            "S5RendererContext +0x90 lane does not contain the requested frame."
        }

        val mode3 = renderMode == 3
        if (mode3) {
            require(frameIndex < contextLaneAtA8.size) {
                "S5RendererContext +0xA8 lane does not contain the requested frame."
            }
            require(frameIndex < contextLaneAtD8Bits.size) {
                "S5RendererContext +0xD8 lane does not contain the requested frame."
            }
        }

        val output = baseRecord.copyOf()
        val buffer = ByteBuffer.wrap(output).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putFloat(PITCH_CENTS_OFFSET, pitchCents)
        buffer.putFloat(CLAMPED_LANE_OFFSET, clampModeIndependentLane(contextLaneAt60[frameIndex]))
        buffer.putInt(SIDE_INPUT_BLEND_WEIGHT_OFFSET, 0)
        buffer.putInt(OPAQUE_FLOAT_LANE_1C_OFFSET, contextLaneAt90Bits[frameIndex])
        buffer.putFloat(
            NORMALIZED_LANE_20_OFFSET,
            if (mode3) normalizeMode3Lane(contextLaneAtA8[frameIndex]) else 0.0f
        )
        buffer.putInt(
            INTERPOLATION_OFFSET_24,
            if (mode3) contextLaneAtD8Bits[frameIndex] else 0
        )
        return output
    }

    /**
     * Mirrors the callback's comparison order for the +0x60 source lane.
     * In particular, NaN follows the native false-comparison path and
     * produces +1.0 rather than propagating NaN.
     */
    internal fun clampModeIndependentLane(value: Float): Float {
        val lowerClamped = if (-1.0f <= value) value else -1.0f
        return if (value <= 1.0f) lowerClamped else 1.0f
    }

    /**
     * Mirrors VSM's asymmetric mode-3 normalization, including IEEE NaN and
     * infinity comparison behavior. Positive and negative scales differ.
     */
    internal fun normalizeMode3Lane(value: Float): Float {
        return if (0.0f <= value) {
            val scaled = value / MODE3_POSITIVE_SCALE
            if (scaled <= 1.0f) scaled else 1.0f
        } else {
            val scaled = value / MODE3_NEGATIVE_SCALE
            if (-1.0f <= scaled) scaled else -1.0f
        }
    }

    const val RECORD_BYTES = 0x28
    const val PITCH_CENTS_OFFSET = 0x08
    const val CLAMPED_LANE_OFFSET = 0x0C
    const val SIDE_INPUT_BLEND_WEIGHT_OFFSET = 0x18
    const val OPAQUE_FLOAT_LANE_1C_OFFSET = 0x1C
    const val NORMALIZED_LANE_20_OFFSET = 0x20
    const val INTERPOLATION_OFFSET_24 = 0x24

    private const val MODE3_POSITIVE_SCALE = 1.5079365f
    private const val MODE3_NEGATIVE_SCALE = 1.484375f
}
