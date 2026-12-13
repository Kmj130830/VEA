package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Portable writer for frame-state lanes recovered from
 * VSM::S5Renderer::renderAsyncRegion.
 *
 * The source arrays are owned value snapshots, not VSM pointers:
 * - local_240 supplies the per-frame pitch contribution;
 * - S5RendererContext +0x60 supplies the +0x0C float lane;
 * - context +0x90 supplies the raw +0x1C word;
 * - context +0xA8 supplies the mode-3 +0x20 float;
 * - context +0xD8 supplies the mode-3 +0x24 raw word.
 */
internal object S5MegpoidRegionFrameStateBuilder {
    /**
     * Builds one 0x28-byte frame-state value using a shared callback frame
     * index. Only fields with a recovered producer contract are replaced;
     * all other bytes in [baseRecord] are kept unchanged.
     */
    fun build(
        baseRecord: ByteArray,
        frameIndex: Int,
        perFramePitchContributionCents: FloatArray,
        pitchOffsetCents: Float,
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
        require(frameIndex < perFramePitchContributionCents.size) {
            "Per-frame pitch contribution does not contain the requested frame."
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

        val pitchCents = clampPitchCents(
            perFramePitchContributionCents[frameIndex] + pitchOffsetCents
        )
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
     * The callback adds the parent's pitch offset, maps NaN to -6900 cents,
     * then clamps the result to [-6900, 6200]. Positive infinity therefore
     * becomes +6200 and negative infinity becomes -6900.
     */
    internal fun clampPitchCents(value: Float): Float = when {
        value.isNaN() -> MIN_PITCH_CENTS
        value < MIN_PITCH_CENTS -> MIN_PITCH_CENTS
        value > MAX_PITCH_CENTS -> MAX_PITCH_CENTS
        else -> value
    }

    /**
     * Mirrors the callback's comparison order for the +0x60 source lane.
     * NaN follows the native false-comparison path and produces +1.0.
     */
    internal fun clampModeIndependentLane(value: Float): Float {
        val lowerClamped = if (-1.0f <= value) value else -1.0f
        return if (value <= 1.0f) lowerClamped else 1.0f
    }

    /** Mirrors the asymmetric mode-3 normalization and its NaN branch. */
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

    const val MIN_PITCH_CENTS = -6900.0f
    const val MAX_PITCH_CENTS = 6200.0f

    private const val MODE3_POSITIVE_SCALE = 1.5079365f
    private const val MODE3_NEGATIVE_SCALE = 1.484375f
}
