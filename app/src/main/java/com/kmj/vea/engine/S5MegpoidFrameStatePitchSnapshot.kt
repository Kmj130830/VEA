package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Evidence-backed view of the pitch field in the S5API region-render
 * frame-state record passed to Func_92864e29.
 *
 * VSM's renderAsyncRegion callback writes the frame-state pitch value at
 * +0x08, and Func_92864e29 reads that float as pitch cents before converting
 * it to F0 in Hz. Other record fields remain opaque here; this snapshot does
 * not guess their types or serialize native pointers.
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

    /** Raw pitch scalar read as little-endian float32 from record +0x08. */
    val pitchCents: Float
        get() = ByteBuffer.wrap(
            bytes,
            PITCH_CENTS_OFFSET,
            Float.SIZE_BYTES
        ).order(ByteOrder.LITTLE_ENDIAN).float

    /** Uses the supplied voicebank bounds; does not apply a guessed default. */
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

    companion object {
        const val PITCH_CENTS_OFFSET = 0x08
        const val MIN_RECORD_PREFIX_BYTES = PITCH_CENTS_OFFSET + Float.SIZE_BYTES
    }
}
