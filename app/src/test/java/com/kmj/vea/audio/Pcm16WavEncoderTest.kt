package com.kmj.vea.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream

class Pcm16WavEncoderTest {
    @Test
    fun writesPcm16MonoHeaderAndSignedSamples() {
        val output = ByteArrayOutputStream()
        val encoder = Pcm16WavEncoder(
            output = output,
            sampleRate = 44_100,
            channelCount = 1,
            expectedFrameCount = 5
        )

        encoder.writeInterleaved(floatArrayOf(-1f, -0.5f, 0f, 0.5f, 1f))
        encoder.finish()

        val wav = output.toByteArray()
        assertEquals(54, wav.size)
        assertEquals("RIFF", ascii(wav, 0))
        assertEquals(46L, uint32(wav, 4))
        assertEquals("WAVE", ascii(wav, 8))
        assertEquals("fmt ", ascii(wav, 12))
        assertEquals(16L, uint32(wav, 16))
        assertEquals(1, uint16(wav, 20))
        assertEquals(1, uint16(wav, 22))
        assertEquals(44_100L, uint32(wav, 24))
        assertEquals(88_200L, uint32(wav, 28))
        assertEquals(2, uint16(wav, 32))
        assertEquals(16, uint16(wav, 34))
        assertEquals("data", ascii(wav, 36))
        assertEquals(10L, uint32(wav, 40))
        assertArrayEquals(
            intArrayOf(-32768, -16384, 0, 16384, 32767),
            IntArray(5) { index -> int16(wav, 44 + index * 2) }
        )
        assertEquals(5L, encoder.framesWritten)
    }

    @Test
    fun writesStereoInterleavedFramesWithCorrectByteRateAndAlignment() {
        val output = ByteArrayOutputStream()
        val encoder = Pcm16WavEncoder(
            output = output,
            sampleRate = 48_000,
            channelCount = 2,
            expectedFrameCount = 2
        )

        encoder.writeInterleaved(floatArrayOf(0.25f, -0.25f, 0.5f, -0.5f))
        encoder.finish()

        val wav = output.toByteArray()
        assertEquals(52, wav.size)
        assertEquals(2, uint16(wav, 22))
        assertEquals(192_000L, uint32(wav, 28))
        assertEquals(4, uint16(wav, 32))
        assertEquals(8L, uint32(wav, 40))
        assertEquals(2L, encoder.framesWritten)
    }

    @Test
    fun incompleteFinishCanBeCompletedAndRetried() {
        val output = ByteArrayOutputStream()
        val encoder = Pcm16WavEncoder(output, 44_100, 1, 2)
        encoder.writeInterleaved(floatArrayOf(0.1f))

        assertThrows(IllegalStateException::class.java) {
            encoder.finish()
        }
        assertEquals(1L, encoder.framesWritten)

        encoder.writeInterleaved(floatArrayOf(0.2f))
        encoder.finish()
        assertEquals(48, output.size())
    }

    @Test
    fun rejectsNonFiniteSamplesBeforeWritingAnyAudioBytes() {
        val output = ByteArrayOutputStream()
        val encoder = Pcm16WavEncoder(output, 44_100, 1, 2)

        assertThrows(IllegalArgumentException::class.java) {
            encoder.writeInterleaved(floatArrayOf(0.1f, Float.NaN))
        }

        assertEquals(44, output.size())
        assertEquals(0L, encoder.framesWritten)
    }

    @Test
    fun rejectsPartialFramesAndSampleCountOverflow() {
        val output = ByteArrayOutputStream()
        val encoder = Pcm16WavEncoder(output, 44_100, 2, 1)

        assertThrows(IllegalArgumentException::class.java) {
            encoder.writeInterleaved(floatArrayOf(0.25f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            encoder.writeInterleaved(floatArrayOf(0f, 0f, 0f, 0f))
        }
        assertEquals(44, output.size())
        assertEquals(0L, encoder.framesWritten)
    }

    @Test
    fun rejectsInvalidWaveGeometryBeforeWritingHeader() {
        assertThrows(IllegalArgumentException::class.java) {
            Pcm16WavEncoder(ByteArrayOutputStream(), 7_999, 1, 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Pcm16WavEncoder(ByteArrayOutputStream(), 44_100, 0, 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Pcm16WavEncoder(ByteArrayOutputStream(), 44_100, 1, 2_147_483_648L)
        }
    }

    private fun ascii(bytes: ByteArray, offset: Int): String =
        String(bytes, offset, 4, Charsets.US_ASCII)

    private fun uint16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun int16(bytes: ByteArray, offset: Int): Int {
        val value = uint16(bytes, offset)
        return if (value and 0x8000 != 0) value - 0x1_0000 else value
    }

    private fun uint32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)
}
