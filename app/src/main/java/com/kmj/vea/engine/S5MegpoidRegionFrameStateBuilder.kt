package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Portable writer for the frame-state lanes whose producer behavior has
 * been recovered from VSM::S5Renderer::renderAsyncRegion.
 *
 * The caller supplies the already-prepared record prefix so that fields
 * not yet recovered remain untouched. The three context arrays are value
 * snapshots of the frame-indexed ranges at S5RendererContext +0x60,
 * +0x138 and +0x168; this class never stores native pointers.
 */
internal object S5MegpoidRegionFrameStateBuilder {
    /**
     * Copies one callback frame into [baseRecord], replacing only fields
     * with a recovered writer contract.
     *
     * +0x1C copies a raw float32 word from context +0x60 in every mode.
     * +0x20 normalizes the context +0x138 float only in mode 3.
     * +0x24 copies the context +0x168 float32 word only in mode 3.
     */
    fun build(
        baseRecord: ByteArray,
        frameIndex: Int,
        pitchCents: Float,
        clampedLaneValue: Float,
        contextLaneAt60: FloatArray,
        contextLaneAt138: FloatArray,
        contextLaneAt168: FloatArray,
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
        require(clampedLaneValue.isFinite() && clampedLaneValue in -1.0f..1.0f) {
            "Frame-state +0x0C lane must be finite and within [-1.0, 1.0]."
        }
        require(frameIndex < contextLaneAt60.size) {
            "S5RendererContext +0x60 lane does not contain the requested frame."
        }

        val mode3 = renderMode == 3
        if (mode3) {
            require(frameIndex < contextLaneAt138.size) {
                "S5RendererContext +0x138 lane does not contain the requested frame."
            }
            require(frameIndex < contextLaneAt168.size) {
                "S5RendererContext +0x168 lane does not contain the requested frame."
            }
        }

        val output = baseRecord.copyOf()
        val buffer = ByteBuffer.wrap(output).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putFloat(PITCH_CENTS_OFFSET, pitchCents)
        buffer.putFloat(CLAMPED_LANE_OFFSET, clampedLaneValue)
        buffer.putInt(SIDE_INPUT_BLEND_WEIGHT_OFFSET, 0)
        buffer.putInt(OPAQUE_FLOAT_LANE_1C_OFFSET, contextLaneAt60[frameIndex].toRawBits())
        buffer.putFloat(
            NORMALIZED_LANE_20_OFFSET,
            if (mode3) normalizeMode3Lane(contextLaneAt138[frameIndex]) else 0.0f
        )
        buffer.putInt(
            INTERPOLATION_OFFSET_24,
            if (mode3) contextLaneAt168[frameIndex].toRawBits() else 0
        )
        return output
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
