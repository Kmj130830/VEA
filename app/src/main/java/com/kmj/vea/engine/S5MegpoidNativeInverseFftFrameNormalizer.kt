package com.kmj.vea.engine

/**
 * Post-processes the real time-domain frame produced by FUN_180040630(mode=1).
 *
 * FUN_18012C740 divides exactly fftSize Float samples by fftSize before
 * writing the frame into its overlap-history path. This helper deliberately
 * does not perform the inverse transform or overlap-add itself.
 */
object S5MegpoidNativeInverseFftFrameNormalizer {
    fun normalizeInPlace(timeDomainFrame: FloatArray, fftSize: Int) {
        require(fftSize > 0) {
            "Native inverse FFT size must be positive."
        }
        require(timeDomainFrame.size >= fftSize) {
            "Inverse FFT frame must contain at least fftSize time-domain samples."
        }

        val divisor = fftSize.toFloat()
        for (index in 0 until fftSize) {
            timeDomainFrame[index] = timeDomainFrame[index] / divisor
        }
    }

    fun normalizedCopy(timeDomainFrame: FloatArray, fftSize: Int): FloatArray {
        val copy = timeDomainFrame.copyOf()
        normalizeInPlace(copy, fftSize)
        return copy
    }
}
