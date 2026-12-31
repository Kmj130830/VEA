package com.kmj.vea.engine

/**
 * Exact one-sided complex-spectrum handoff performed after FUN_180040630.
 *
 * Native copies fftSize / 2 + 1 complex-float bins (two Float values per
 * bin). When the native +0x80 flag is set, it XORs the sign bit of both
 * components in odd-numbered bins. Raw-bit XOR preserves NaN payloads and
 * signed-zero identity.
 */
object S5MegpoidNativeSpectrumHandoff {
    fun copyOneSidedSpectrum(
        fftScratchInterleaved: FloatArray,
        fftSize: Int,
        invertOddBinSigns: Boolean
    ): S5MegpoidNativeOneSidedSpectrum {
        require(fftSize > 0) { "Native FFT size must be positive." }

        val binCountLong = fftSize.toLong() / 2L + 1L
        val requiredFloatCountLong = Math.multiplyExact(binCountLong, 2L)
        require(requiredFloatCountLong <= Int.MAX_VALUE.toLong()) {
            "Native one-sided spectrum is too large for a JVM FloatArray."
        }
        val requiredFloatCount = requiredFloatCountLong.toInt()
        require(fftScratchInterleaved.size >= requiredFloatCount) {
            "FFT scratch buffer is shorter than fftSize / 2 + 1 complex bins."
        }

        val output = fftScratchInterleaved.copyOfRange(0, requiredFloatCount)
        if (invertOddBinSigns) {
            var binIndex = 1
            while (binIndex < binCountLong.toInt()) {
                val componentIndex = binIndex * 2
                output[componentIndex] = flipFloatSignBit(output[componentIndex])
                output[componentIndex + 1] =
                    flipFloatSignBit(output[componentIndex + 1])
                binIndex += 2
            }
        }

        return S5MegpoidNativeOneSidedSpectrum(
            fftSize = fftSize,
            complexBinCount = binCountLong.toInt(),
            interleavedComplexValues = output,
            oddBinSignsInverted = invertOddBinSigns
        )
    }

    private fun flipFloatSignBit(value: Float): Float =
        Float.fromBits(value.toRawBits() xor Int.MIN_VALUE)
}

/** Owned one-sided complex-float spectrum copied out of the native scratch area. */
data class S5MegpoidNativeOneSidedSpectrum(
    val fftSize: Int,
    val complexBinCount: Int,
    /** [real0, imag0, real1, imag1, ...], exactly two Float values per bin. */
    val interleavedComplexValues: FloatArray,
    val oddBinSignsInverted: Boolean
)
