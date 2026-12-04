package com.kmj.vea.audio

import java.io.OutputStream
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Streaming RIFF/WAVE encoder for interleaved IEEE float samples.
 *
 * Output is uncompressed PCM16. The caller supplies the exact frame count so
 * the RIFF header can be written before streaming data to a non-seekable
 * OutputStream. A frame contains one sample per channel.
 *
 * This class only encodes PCM that has already been synthesized; it does not
 * perform voice generation, resampling, normalization, or channel mixing.
 * The supplied OutputStream remains owned by the caller.
 */
class Pcm16WavEncoder(
    private val output: OutputStream,
    val sampleRate: Int,
    val channelCount: Int,
    val expectedFrameCount: Long
) {
    private val blockAlign: Int
    private val expectedDataBytes: Long
    private var finished = false

    var framesWritten: Long = 0
        private set

    init {
        require(sampleRate in MIN_SAMPLE_RATE..MAX_SAMPLE_RATE) {
            "Sample rate must be between $MIN_SAMPLE_RATE and $MAX_SAMPLE_RATE Hz."
        }
        require(channelCount in 1..MAX_CHANNELS) {
            "Channel count must be between 1 and $MAX_CHANNELS."
        }
        require(expectedFrameCount >= 0) { "Expected frame count cannot be negative." }

        blockAlign = Math.multiplyExact(channelCount, BYTES_PER_SAMPLE)
        require(blockAlign <= 0xFFFF) { "WAVE block alignment exceeds its 16-bit field." }

        val byteRate = sampleRate.toLong() * blockAlign.toLong()
        require(byteRate <= UINT32_MAX) { "WAVE byte rate exceeds its 32-bit field." }

        expectedDataBytes = Math.multiplyExact(expectedFrameCount, blockAlign.toLong())
        require(expectedDataBytes <= MAX_RIFF_DATA_BYTES) {
            "PCM data exceeds the maximum size supported by a RIFF/WAVE file."
        }

        writeHeader(byteRate)
    }

    /**
     * Writes interleaved samples in frame order:
     * mono [L0, L1, ...], stereo [L0, R0, L1, R1, ...].
     *
     * The entire requested range is validated before any sample bytes are
     * emitted, so invalid input cannot leave a partially written call.
     */
    @Synchronized
    fun writeInterleaved(
        samples: FloatArray,
        offset: Int = 0,
        sampleCount: Int = samples.size - offset
    ) {
        check(!finished) { "The WAVE encoder has already been finished." }
        require(offset >= 0 && sampleCount >= 0 &&
            offset <= samples.size && sampleCount <= samples.size - offset) {
            "Sample range is outside the supplied FloatArray."
        }
        require(sampleCount % channelCount == 0) {
            "Interleaved sample count must contain complete $channelCount-channel frames."
        }

        val frameCount = sampleCount.toLong() / channelCount
        require(frameCount <= expectedFrameCount - framesWritten) {
            "Writing $frameCount frames would exceed the declared $expectedFrameCount-frame output."
        }
        for (index in offset until offset + sampleCount) {
            require(samples[index].isFinite()) {
                "PCM input contains a non-finite sample at array index $index."
            }
        }

        var sourceIndex = offset
        var remaining = sampleCount
        val maxChunkSamples = MAX_CHUNK_BYTES / BYTES_PER_SAMPLE
        val byteBuffer = ByteArray(MAX_CHUNK_BYTES)

        while (remaining > 0) {
            val chunkSamples = min(remaining, maxChunkSamples)
            var destinationIndex = 0
            val chunkEnd = sourceIndex + chunkSamples
            while (sourceIndex < chunkEnd) {
                val pcm = toPcm16(samples[sourceIndex++])
                byteBuffer[destinationIndex++] = (pcm and 0xFF).toByte()
                byteBuffer[destinationIndex++] = ((pcm ushr 8) and 0xFF).toByte()
            }
            output.write(byteBuffer, 0, destinationIndex)
            remaining -= chunkSamples
        }

        framesWritten += frameCount
    }

    /** Flushes a complete file. The OutputStream is not closed. */
    @Synchronized
    fun finish() {
        check(!finished) { "The WAVE encoder has already been finished." }
        check(framesWritten == expectedFrameCount) {
            "WAVE output is incomplete: wrote $framesWritten of $expectedFrameCount frames."
        }
        output.flush()
        finished = true
    }

    private fun toPcm16(sample: Float): Int {
        val clipped = sample.coerceIn(-1.0f, 1.0f)
        val scaled = if (clipped < 0f) clipped * 32768.0f else clipped * 32767.0f
        return scaled.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
    }

    private fun writeHeader(byteRate: Long) {
        writeAscii("RIFF")
        writeUInt32(expectedDataBytes + RIFF_OVERHEAD_BYTES)
        writeAscii("WAVE")
        writeAscii("fmt ")
        writeUInt32(PCM_FORMAT_CHUNK_BYTES)
        writeUInt16(PCM_FORMAT)
        writeUInt16(channelCount)
        writeUInt32(sampleRate.toLong())
        writeUInt32(byteRate)
        writeUInt16(blockAlign)
        writeUInt16(PCM_BITS_PER_SAMPLE)
        writeAscii("data")
        writeUInt32(expectedDataBytes)
    }

    private fun writeAscii(value: String) {
        for (character in value) output.write(character.code)
    }

    private fun writeUInt16(value: Int) {
        output.write(value and 0xFF)
        output.write((value ushr 8) and 0xFF)
    }

    private fun writeUInt32(value: Long) {
        require(value in 0..UINT32_MAX) { "WAVE header value does not fit in 32 bits." }
        output.write((value and 0xFF).toInt())
        output.write(((value ushr 8) and 0xFF).toInt())
        output.write(((value ushr 16) and 0xFF).toInt())
        output.write(((value ushr 24) and 0xFF).toInt())
    }

    companion object {
        private const val MIN_SAMPLE_RATE = 8_000
        private const val MAX_SAMPLE_RATE = 192_000
        private const val MAX_CHANNELS = 32
        private const val BYTES_PER_SAMPLE = 2
        private const val PCM_FORMAT = 1
        private const val PCM_FORMAT_CHUNK_BYTES = 16L
        private const val PCM_BITS_PER_SAMPLE = 16
        private const val RIFF_OVERHEAD_BYTES = 36L
        private const val UINT32_MAX = 0xFFFF_FFFFL
        private const val MAX_RIFF_DATA_BYTES = UINT32_MAX - RIFF_OVERHEAD_BYTES
        private const val MAX_CHUNK_BYTES = 8192
    }
}
