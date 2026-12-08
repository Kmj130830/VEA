package com.kmj.vea.engine

import kotlin.math.pow

/**
 * Converts the pitch-cents scalar in the VSM frame-state record to the F0
 * value supplied to the S5API excitation generator.
 *
 * Func_92864e29 normally reads the float at frameState +0x08, computes
 * 440 * 2^(cents / 1200), then clamps values >= 40 Hz to the two renderer
 * context bounds. Values below 40 Hz bypass that clamp.
 *
 * The bound fields are intentionally caller-supplied: their storage offsets
 * are observed (+0x17c lower, +0x180 upper), but their active values have not
 * been tied to the Android voicebank options yet.
 */
internal object S5MegpoidFramePitchConverter {
    const val A4_REFERENCE_HZ = 440f
    const val CENTS_PER_OCTAVE = 1200f
    const val LOW_FREQUENCY_CLAMP_BYPASS_HZ = 40f

    fun fromPitchCents(
        pitchCents: Float,
        minimumFrequencyHz: Float,
        maximumFrequencyHz: Float
    ): Float {
        require(pitchCents.isFinite()) {
            "Frame pitch cents must be finite."
        }
        require(minimumFrequencyHz.isFinite() && maximumFrequencyHz.isFinite()) {
            "Native F0 clamp bounds must be finite."
        }
        require(minimumFrequencyHz > 0f && maximumFrequencyHz >= minimumFrequencyHz) {
            "Native F0 clamp bounds must be positive and ordered."
        }

        val frequencyHz = A4_REFERENCE_HZ *
            2.0f.pow(pitchCents / CENTS_PER_OCTAVE)

        return if (frequencyHz < LOW_FREQUENCY_CLAMP_BYPASS_HZ) {
            frequencyHz
        } else {
            frequencyHz.coerceIn(minimumFrequencyHz, maximumFrequencyHz)
        }
    }
}
