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
 * S5API stores the active bounds at render-root +0x17c/+0x180. When no
 * optional pitch_range model property overrides them, the native constructor
 * defaults resolve to 150 Hz and 880 Hz. Callers can still provide explicit
 * bounds for a model that supplies a custom pitch_range.
 */
internal object S5MegpoidFramePitchConverter {
    const val A4_REFERENCE_HZ = 440f
    const val CENTS_PER_OCTAVE = 1200f
    const val LOW_FREQUENCY_CLAMP_BYPASS_HZ = 40f

    /** Defaults decoded from FUN_1800697F0 when pitch_range is absent. */
    const val DEFAULT_MINIMUM_FREQUENCY_HZ = 150f
    const val DEFAULT_MAXIMUM_FREQUENCY_HZ = 880f

    /** Uses the native constructor fallback bounds (150..880 Hz). */
    fun fromPitchCents(pitchCents: Float): Float =
        fromPitchCents(
            pitchCents = pitchCents,
            minimumFrequencyHz = DEFAULT_MINIMUM_FREQUENCY_HZ,
            maximumFrequencyHz = DEFAULT_MAXIMUM_FREQUENCY_HZ
        )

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
