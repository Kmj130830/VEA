package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeSpectrumHandoffTest {
    @Test
    fun copiesExactlyOneSidedComplexBinCountForEvenFft() {
        val scratch = floatArrayOf(
            0f, 1f,
            2f, 3f,
            4f, 5f,
            6f, 7f,
            8f, 9f,
            10f, 11f
        )

        val spectrum = S5MegpoidNativeSpectrumHandoff.copyOneSidedSpectrum(
            fftScratchInterleaved = scratch,
            fftSize = 8,
            invertOddBinSigns = false
        )

        assertEquals(5, spectrum.complexBinCount)
        assertArrayEquals(scratch.copyOfRange(0, 10), spectrum.interleavedComplexValues, 0f)
        assertEquals(false, spectrum.oddBinSignsInverted)
        assertNotSame(scratch, spectrum.interleavedComplexValues)
    }

    @Test
    fun copiesCorrectOneSidedBinCountForOddFft() {
        val scratch = FloatArray(12) { it.toFloat() }
        val spectrum = S5MegpoidNativeSpectrumHandoff.copyOneSidedSpectrum(
            fftScratchInterleaved = scratch,
            fftSize = 9,
            invertOddBinSigns = false
        )

        assertEquals(5, spectrum.complexBinCount)
        assertArrayEquals(scratch.copyOfRange(0, 10), spectrum.interleavedComplexValues, 0f)
    }

    @Test
    fun flipsBothComponentsOfOddBinsOnly() {
        val scratch = floatArrayOf(
            1f, -1f,
            2f, -2f,
            3f, -3f,
            4f, -4f,
            5f, -5f
        )
        val spectrum = S5MegpoidNativeSpectrumHandoff.copyOneSidedSpectrum(
            fftScratchInterleaved = scratch,
            fftSize = 8,
            invertOddBinSigns = true
        )

        assertArrayEquals(
            floatArrayOf(1f, -1f, -2f, 2f, 3f, -3f, -4f, 4f, 5f, -5f),
            spectrum.interleavedComplexValues,
            0f
        )
        assertEquals(true, spectrum.oddBinSignsInverted)
    }

    @Test
    fun preservesRawNanPayloadAndFlipsSignedZeroBitExactly() {
        val nanPayload = Float.fromBits(0x7fc12345)
        val scratch = floatArrayOf(
            1f, 2f,
            nanPayload, -0.0f,
            3f, 4f
        )
        val spectrum = S5MegpoidNativeSpectrumHandoff.copyOneSidedSpectrum(
            fftScratchInterleaved = scratch,
            fftSize = 4,
            invertOddBinSigns = true
        )

        assertEquals(
            nanPayload.toRawBits() xor Int.MIN_VALUE,
            spectrum.interleavedComplexValues[2].toRawBits()
        )
        assertEquals(
            (-0.0f).toRawBits() xor Int.MIN_VALUE,
            spectrum.interleavedComplexValues[3].toRawBits()
        )
    }

    @Test
    fun rejectsInvalidFftSizeAndShortScratchBuffer() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeSpectrumHandoff.copyOneSidedSpectrum(
                fftScratchInterleaved = floatArrayOf(),
                fftSize = 0,
                invertOddBinSigns = false
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeSpectrumHandoff.copyOneSidedSpectrum(
                fftScratchInterleaved = floatArrayOf(1f, 2f, 3f),
                fftSize = 4,
                invertOddBinSigns = false
            )
        }
    }
}
