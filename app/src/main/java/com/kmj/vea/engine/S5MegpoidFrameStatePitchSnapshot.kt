package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Evidence-backed view of selected scalar fields in the S5API region-render
 * frame-state record passed to Func_92864e29.
 *
 * VSM's renderAsyncRegion callback writes pitch cents at +0x08, a saturated
 * float lane at +0x0C, a zero blend weight at +0x18, a copied float lane at
 * +0x1C, a normalized float at +0x20, and an interpolation offset at +0x24.
 * The higher-level meanings of the opaque lanes remain unresolved.
 * All bytes are copied and preserved; this is not a native pointer-bearing
 * struct and does not create or invoke a render handle.
 */
internal class S5MegpoidFrameStatePitchSnapshot(rawRecord: ByteArray) {
    private val bytes = rawRecord.copyOf()

    init {
        require(bytes.size >= MIN_RECORD_PREFIX_BYTES) {
            "Frame-state pitch snapshot requires bytes through offset +0x0B."
        }
        require(pitchCents.isFinite()) {
            "Frame-state pitch cents must be finite."
        }
    }

    /** Pitch scalar read as little-endian float32 from record +0x08. */
    val pitchCents: Float
        get() = readFloat32(PITCH_CENTS_OFFSET)

    /**
     * The callback saturates this +0x0C float to [-1.0, 1.0].
     * Its higher-level parameter meaning is unknown.
     */
    val clampedLaneValue: Float
        get() {
            val value = readFloat32(CLAMPED_LANE_OFFSET)
            require(value.isFinite() && value in -1.0f..1.0f) {
                "Frame-state +0x0C lane must be finite and within [-1.0, 1.0]."
            }
            return value
        }

    /**
     * S5API reads +0x18 as a side-input blend weight in its mode-2 path.
     * The VSM region callback currently writes zero at this offset.
     */
    val sideInputBlendWeight18: Float
        get() = readFloat32(SIDE_INPUT_BLEND_WEIGHT_OFFSET)

    /**
     * Bit-preserving float interpretation of the copied +0x1C lane.
     * S5API retains it in per-frame history and uses its value in a
     * non-zero-gated sample-remapping path. Its control name/units are unknown.
     */
    val opaqueFloatLane1C: Float
        get() = readFloat32(OPAQUE_FLOAT_LANE_1C_OFFSET)

    /**
     * The callback normalizes this mode-3 float to [-1.0, 1.0], else writes
     * zero. S5API retains it as a per-frame scalar; its semantic name is unknown.
     */
    val normalizedLaneValue20: Float
        get() {
            val value = readFloat32(NORMALIZED_LANE_20_OFFSET)
            require(value.isFinite() && value in -1.0f..1.0f) {
                "Frame-state +0x20 lane must be finite and within [-1.0, 1.0]."
            }
            return value
        }

    /**
     * S5API uses (+0x24 + 1.0) as a vector interpolation coefficient.
     * No producer-side clamp was recovered, so the raw float is preserved.
     */
    val interpolationOffset24: Float
        get() = readFloat32(INTERPOLATION_OFFSET_24)

    /** Uses supplied voicebank bounds; does not apply a guessed default. */
    fun fundamentalFrequencyHz(bounds: S5MegpoidFramePitchBounds): Float =
        S5MegpoidFramePitchConverter.fromPitchCents(pitchCents, bounds)

    /** Returns every captured byte, including still-opaque fields. */
    fun copyRawRecord(): ByteArray = bytes.copyOf()

    /** Copies an unclassified range for later evidence-backed inspection. */
    fun copyOpaqueRange(offset: Int, length: Int): ByteArray {
        require(offset >= 0 && length >= 0 && offset.toLong() + length <= bytes.size.toLong()) {
            "Requested opaque frame-state range is outside the captured record."
        }
        return bytes.copyOfRange(offset, offset + length)
    }

    private fun readFloat32(offset: Int): Float {
        require(offset >= 0 && offset.toLong() + Float.SIZE_BYTES <= bytes.size.toLong()) {
            "Frame-state float at +0x${offset.toString(16)} is outside the captured record."
        }
        return ByteBuffer.wrap(bytes, offset, Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .float
    }

    companion object {
        const val PITCH_CENTS_OFFSET = 0x08
        const val MIN_RECORD_PREFIX_BYTES = PITCH_CENTS_OFFSET + Float.SIZE_BYTES
        const val CLAMPED_LANE_OFFSET = 0x0C
        const val SIDE_INPUT_BLEND_WEIGHT_OFFSET = 0x18
        const val OPAQUE_FLOAT_LANE_1C_OFFSET = 0x1C
        const val NORMALIZED_LANE_20_OFFSET = 0x20
        const val INTERPOLATION_OFFSET_24 = 0x24
        const val FRAME_STATE_RECORD_BYTES = 0x28
    }
}
