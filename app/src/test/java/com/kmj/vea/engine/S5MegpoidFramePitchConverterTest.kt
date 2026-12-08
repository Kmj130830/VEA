package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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
            120f,
            S5MegpoidFramePitchConverter.fromPitchCents(
                pitchCents = -2400f,
                minimumFrequencyHz = 120f,
                maximumFrequencyHz = 700f
            ),
            1e-4f
        )
        assertEquals(
            700f,
            S5MegpoidFramePitchConverter.fromPitchCents(
                pitchCents = 2400f,
                minimumFrequencyHz = 120f,
                maximumFrequencyHz = 700f
            ),
            1e-3f
        )
    }
    @Test
    fun suppliedMegpoidPitchRangeSetsMinimumToMinus1049Cents() {
        val tree = S5ModelObjectTree.parseUtf8(
            """{
              "0f457de4deea73b586c1096a67f5043d": "2f9585e327df5df9eaffdbabc4b52d8b",
              "6b78ce9af1743762545fa180158733ea": {
                "df5abecc6dfa319734eeaf3302b43ae5": 1,
                "151173e29449dcc9406d5b1a36650050": 1,
                "1982036396871edbf206dbde09710e55": {
                  "c141aee69982d610c6c43015916db111": -1049
                }
              }
            }"""
        )

        val bounds = S5MegpoidFramePitchBounds.fromModelTree(tree)

        assertEquals(-1049f, bounds.minimumPitchCents, 0f)
        assertEquals(1200f, bounds.maximumPitchCents, 0f)
        assertEquals(-3600f, bounds.minimumAllowedPitchCents, 0f)
        assertEquals(1200f, bounds.maximumAllowedPitchCents, 0f)
        assertEquals(240.05032f, bounds.minimumFrequencyHz, 1e-3f)
        assertEquals(880f, bounds.maximumFrequencyHz, 1e-3f)
        assertEquals(
            240.05032f,
            S5MegpoidFramePitchConverter.fromPitchCents(-2400f, bounds),
            1e-3f
        )
    }

    @Test
    fun missingPitchRangeUsesNative150To880HzFallback() {
        val bounds = S5MegpoidFramePitchBounds.fromModelTree(
            S5ModelObjectTree.parseUtf8("""{}""")
        )

        assertEquals(150f, bounds.minimumFrequencyHz, 2e-3f)
        assertEquals(880f, bounds.maximumFrequencyHz, 1e-3f)
    }

    @Test
    fun pitchRangeReaderVersionAboveOneIsRejected() {
        val tree = S5ModelObjectTree.parseUtf8(
            """{
              "0f457de4deea73b586c1096a67f5043d": "2f9585e327df5df9eaffdbabc4b52d8b",
              "6b78ce9af1743762545fa180158733ea": {
                "151173e29449dcc9406d5b1a36650050": 2
              }
            }"""
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFramePitchBounds.fromModelTree(tree)
        }
    }

    @Test
    fun invalidPitchRangeFallsBackAsOneAtomicConfiguration() {
        val tree = S5ModelObjectTree.parseUtf8(
            """{
              "0f457de4deea73b586c1096a67f5043d": "2f9585e327df5df9eaffdbabc4b52d8b",
              "6b78ce9af1743762545fa180158733ea": {
                "151173e29449dcc9406d5b1a36650050": 1,
                "1982036396871edbf206dbde09710e55": {
                  "c141aee69982d610c6c43015916db111": 1000,
                  "d338548ce0176dce9ca8563ac6be1892": 900
                }
              }
            }"""
        )
        val bounds = S5MegpoidFramePitchBounds.fromModelTree(tree)

        assertEquals(150f, bounds.minimumFrequencyHz, 2e-3f)
        assertEquals(880f, bounds.maximumFrequencyHz, 1e-3f)
    }

    @Test
    fun pitchRangeIsIgnoredOutsideNativeModelModeThree() {
        val tree = S5ModelObjectTree.parseUtf8(
            """{
              "0f457de4deea73b586c1096a67f5043d": "33b7e0362ddc29ee3680fb4ec0cd444e",
              "6b78ce9af1743762545fa180158733ea": {
                "151173e29449dcc9406d5b1a36650050": 1,
                "1982036396871edbf206dbde09710e55": {
                  "c141aee69982d610c6c43015916db111": -1049
                }
              }
            }"""
        )

        val bounds = S5MegpoidFramePitchBounds.fromModelTree(tree)

        assertEquals(150f, bounds.minimumFrequencyHz, 2e-3f)
        assertEquals(880f, bounds.maximumFrequencyHz, 1e-3f)
    }

}
