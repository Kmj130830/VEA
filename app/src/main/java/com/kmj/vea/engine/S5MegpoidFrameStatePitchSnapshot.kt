package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Evidence-backed view of selected scalar fields in the S5API region-render
 * frame-state record passed to Func_92864e29.
 *
 * VSM's renderAsyncRegion callback writes pitch cents at +0x08 and a
 * saturated float lane at +0x0C. The producer meaning of the latter lane
 * is not recovered, so it is deliberately exposed without a semantic name.
 * All other record bytes remain opaque and are preserved byte-for-byte.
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
     * The callback writes this float at +0x0C after saturating its source
     * value to [-1.0, 1.0]. Its higher-level parameter meaning is unknown.
     */
    val clampedLaneValue: Float
        get() {
            require(bytes.size >= CLAMPED_LANE_END_OFFSET) {
                "Frame-state lane requires bytes through offset +0x0F."
            }
            val value = readFloat32(CLAMPED_LANE_OFFSET)
            require(value.isFinite() && value in -1.0f..1.0f) {
                "Frame-state lane must be finite and within [-1.0, 1.0]."
            }
            return value
        }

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

    private fun readFloat32(offset: Int): Float =
        ByteBuffer.wrap(bytes, offset, Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .float

    companion object {
        const val PITCH_CENTS_OFFSET = 0x08
        const val MIN_RECORD_PREFIX_BYTES = PITCH_CENTS_OFFSET + Float.SIZE_BYTES
        const val CLAMPED_LANE_OFFSET = 0x0C
        const val CLAMPED_LANE_END_OFFSET = CLAMPED_LANE_OFFSET + Float.SIZE_BYTES
    }
}
