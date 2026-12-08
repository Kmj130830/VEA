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

    /** Applies the exact F0 bounds prepared from the active voicebank's VTB2. */
    fun fromPitchCents(
        pitchCents: Float,
        bounds: S5MegpoidFramePitchBounds
    ): Float = fromPitchCents(
        pitchCents = pitchCents,
        minimumFrequencyHz = bounds.minimumFrequencyHz,
        maximumFrequencyHz = bounds.maximumFrequencyHz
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

/**
 * The render-root pitch limits produced by FUN_1800697F0.
 *
 * The first pair defines the active F0 clamp (root +0x17c/+0x180) after
 * conversion from cents. The second pair is the separate allowed pitch-range
 * interval stored at root +0x174/+0x178; it is validated and retained, but is
 * not the active per-frame F0 clamp.
 */
internal data class S5MegpoidFramePitchBounds(
    val minimumPitchCents: Float,
    val maximumPitchCents: Float,
    val minimumAllowedPitchCents: Float,
    val maximumAllowedPitchCents: Float
) {
    val minimumFrequencyHz: Float
        get() = S5MegpoidFramePitchConverter.A4_REFERENCE_HZ *
            2.0f.pow(minimumPitchCents / S5MegpoidFramePitchConverter.CENTS_PER_OCTAVE)

    val maximumFrequencyHz: Float
        get() = S5MegpoidFramePitchConverter.A4_REFERENCE_HZ *
            2.0f.pow(maximumPitchCents / S5MegpoidFramePitchConverter.CENTS_PER_OCTAVE)

    init {
        require(minimumPitchCents.isFinite() && maximumPitchCents.isFinite())
        require(minimumAllowedPitchCents.isFinite() && maximumAllowedPitchCents.isFinite())
        require(minimumPitchCents < maximumPitchCents)
        require(minimumAllowedPitchCents < maximumAllowedPitchCents)
    }

    companion object {
        private const val RENDER_ROOT_MODE_KEY = "0f457de4deea73b586c1096a67f5043d"
        private const val RENDER_ROOT_MODE_1 = "33b7e0362ddc29ee3680fb4ec0cd444e"
        private const val RENDER_ROOT_MODE_2 = "54b41d56a2014ccfcc0c39ad7c738d62"
        private const val RENDER_ROOT_MODE_3 = "2f9585e327df5df9eaffdbabc4b52d8b"
        private const val PITCH_RANGE_KEY = "6b78ce9af1743762545fa180158733ea"
        private const val READER_VERSION_KEY = "151173e29449dcc9406d5b1a36650050"
        private const val RANGE_VALUES_KEY = "1982036396871edbf206dbde09710e55"
        private const val MINIMUM_PITCH_KEY = "c141aee69982d610c6c43015916db111"
        private const val MAXIMUM_PITCH_KEY = "d338548ce0176dce9ca8563ac6be1892"
        private const val MINIMUM_ALLOWED_PITCH_KEY = "3d9e6c232e03800e9c1f711264ec1aec"
        private const val MAXIMUM_ALLOWED_PITCH_KEY = "67654c65efdc6b1f30aa6e7d799663bf"

        // FUN_1800697F0's no-pitch_range defaults: 150..880 Hz and -3600..1200 cents.
        private val DEFAULT_MINIMUM_PITCH_CENTS =
            (kotlin.math.ln(0.34090909361839294f) / kotlin.math.ln(2f)) * 1200f

        val DEFAULT = S5MegpoidFramePitchBounds(
            minimumPitchCents = DEFAULT_MINIMUM_PITCH_CENTS,
            maximumPitchCents = 1200f,
            minimumAllowedPitchCents = -3600f,
            maximumAllowedPitchCents = 1200f
        )

        /**
         * Reads the hashed pitch_range subtree from the selected VTB2 root.
         * Unsupported reader versions fail closed like the native parser.
         * A malformed or internally inconsistent optional override leaves
         * the constructor defaults unchanged.
         */
        fun fromModelTree(tree: S5ModelObjectTree): S5MegpoidFramePitchBounds {
            // Func_47a12a73 sets root +0x20 from this selector. Only the third
            // native model type enters FUN_1800697F0's pitch_range reader.
            val selectedMode = (tree.findByLookupKey(RENDER_ROOT_MODE_KEY)
                as? S5ModelValue.StringValue)?.value
            if (selectedMode != RENDER_ROOT_MODE_3) return DEFAULT

            val pitchRange = tree.findByLookupKey(PITCH_RANGE_KEY)
                as? S5ModelValue.ObjectValue ?: return DEFAULT

            val version = (pitchRange.fields[READER_VERSION_KEY] as? S5ModelValue.NumberValue)
                ?.value
            if (version != null && version.toInt() > 1) {
                throw IllegalArgumentException("pitch_range requires a newer reader.")
            }

            val values = pitchRange.fields[RANGE_VALUES_KEY]
                as? S5ModelValue.ObjectValue ?: return DEFAULT

            fun numeric(key: String, fallback: Float): Float {
                val value = (values.fields[key] as? S5ModelValue.NumberValue)?.value
                    ?: return fallback
                if (!value.isFinite() || value < -Float.MAX_VALUE || value > Float.MAX_VALUE) {
                    return Float.NaN
                }
                return value.toFloat()
            }

            val minimum = numeric(MINIMUM_PITCH_KEY, DEFAULT.minimumPitchCents)
            val maximum = numeric(MAXIMUM_PITCH_KEY, DEFAULT.maximumPitchCents)
            val allowedMinimum = numeric(
                MINIMUM_ALLOWED_PITCH_KEY,
                DEFAULT.minimumAllowedPitchCents
            ).coerceAtLeast(-3600f)
            val allowedMaximum = numeric(
                MAXIMUM_ALLOWED_PITCH_KEY,
                DEFAULT.maximumAllowedPitchCents
            ).coerceAtMost(1200f)

            if (!minimum.isFinite() || !maximum.isFinite() ||
                !allowedMinimum.isFinite() || !allowedMaximum.isFinite() ||
                minimum >= maximum || allowedMinimum >= allowedMaximum) {
                return DEFAULT
            }

            return S5MegpoidFramePitchBounds(
                minimumPitchCents = minimum,
                maximumPitchCents = maximum,
                minimumAllowedPitchCents = allowedMinimum,
                maximumAllowedPitchCents = allowedMaximum
            )
        }
    }
}

