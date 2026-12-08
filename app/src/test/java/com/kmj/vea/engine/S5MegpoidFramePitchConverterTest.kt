package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class S5MegpoidFramePitchConverterTest {
    @Test
    fun nativeFallbackBoundsResolveTo150And880Hz() {
        assertEquals(150f, S5MegpoidFramePitchConverter.DEFAULT_MINIMUM_FREQUENCY_HZ, 0f)
        assertEquals(880f, S5MegpoidFramePitchConverter.DEFAULT_MAXIMUM_FREQUENCY_HZ, 0f)

        // A4-relative -2400 cents is 110 Hz and clamps up to 150 Hz.
        assertEquals(150f, S5MegpoidFramePitchConverter.fromPitchCents(-2400f), 1e-4f)
        // +2400 cents is 1760 Hz and clamps down to 880 Hz.
        assertEquals(880f, S5MegpoidFramePitchConverter.fromPitchCents(2400f), 1e-3f)
        assertEquals(440f, S5MegpoidFramePitchConverter.fromPitchCents(0f), 1e-5f)
    }

    @Test
    fun sub40HzPitchBypassesNativeF0Clamp() {
        // -4800 cents from A4 is 27.5 Hz; native code bypasses the range clamp.
        assertEquals(27.5f, S5MegpoidFramePitchConverter.fromPitchCents(-4800f), 1e-5f)
    }

    @Test
    fun explicitPitchRangeOverridesNativeFallbackBounds() {
        // Keep the custom-range path available for model pitch_range overrides.
        assertEquals(
            100f,
            S5MegpoidFramePitchConverter.fromPitchCents(
                pitchCents = -2400f,
                minimumFrequencyHz = 100f,
                maximumFrequencyHz = 700f
            ),
            1e-4f
        )
        assertEquals(
            700f,
            S5MegpoidFramePitchConverter.fromPitchCents(
                pitchCents = 2400f,
                minimumFrequencyHz = 100f,
                maximumFrequencyHz = 700f
            ),
            1e-3f
        )
    }
}
