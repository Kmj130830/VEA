package com.kmj.vea.engine

/**
 * Implements the zero-fill invocation of FUN_18000FA00 used by
 * FUN_18012C740 before overlap-add.
 *
 * The native call passes an end pointer equal to output + frameSampleCount
 * and a zero fill value, so exactly that many Float elements are cleared.
 */
object S5MegpoidNativeWaveformFrameClearer {
    fun clearZeroInPlace(outputFrame: FloatArray, frameSampleCount: Int) {
        require(frameSampleCount >= 0) {
            "Native waveform frame sample count cannot be negative."
        }
        require(outputFrame.size >= frameSampleCount) {
            "Waveform output buffer is shorter than the requested frame range."
        }
        java.util.Arrays.fill(outputFrame, 0, frameSampleCount, 0.0f)
    }
}
