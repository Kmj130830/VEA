package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VsmComposedNotePitchFrameBuilderTest {
    @Test
    fun addsMidiBaselineDirectPitchAndProviderContribution() {
        val snapshot = VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 60,
            directPitchCentsByWindowFrame = floatArrayOf(20f, -30f),
            windowStartFrameIndex = 1L,
            providerPitchContributionCentsByFrame = floatArrayOf(100f, 5f, 10f)
        )

        // MIDI 60 -> (60 * 100) - 6900 = -900 cents.
        assertEquals(-875f, snapshot.frameAt(0).composedPitchCents, 0f)
        assertEquals(-920f, snapshot.frameAt(1).composedPitchCents, 0f)
        assertEquals(20f, snapshot.frameAt(0).directPitchCents, 0f)
        assertEquals(-30f, snapshot.frameAt(1).directPitchCents, 0f)
        assertEquals(
            snapshot.frameAt(0).composedPitchCents,
            snapshot.frameAt(0).composedPitchCentsDuplicate,
            0f
        )
        assertEquals(
            snapshot.frameAt(1).composedPitchCents,
            snapshot.frameAt(1).composedPitchCentsDuplicate,
            0f
        )
    }

    @Test
    fun scheduledNoteDirectPitchUsesNativeFrameTimeAndAbsoluteProviderIndex() {
        val note = VsmScheduledNote(
            trackId = "track",
            clipId = "clip",
            noteId = "bent",
            absoluteStartTick = 480L,
            durationTicks = 480L,
            absoluteStartSample = 22_050L,
            frameOffsetInChunk = 34,
            pitch = 69,
            durationSamples = 22_050L,
            sampleRate = 44_100,
            lyric = "la",
            phoneme = "l a",
            pitchPoints = listOf(
                VsmScheduledPitchPoint(0, 22_050L, -25),
                VsmScheduledPitchPoint(240, 33_075L, 45),
                VsmScheduledPitchPoint(480, 44_100L, -10)
            )
        )
        val provider = FloatArray(260) { it * 0.1f }

        val snapshot = VsmComposedNotePitchFrameBuilder.buildForScheduledNote(
            note = note,
            tempoMap = VsmTempoMap(),
            windowStartFrameIndex = 172L,
            frameCount = 87,
            providerPitchContributionCentsByFrame = provider
        )

        // A 0.5 s render lead-in and 256-sample frames map the three
        // note-relative points to absolute frames 172, 215 and 258.
        assertEquals(87, snapshot.frameCount)
        assertEquals(-7.8f, snapshot.frameAt(0).composedPitchCents, 0.001f)
        assertEquals(66.5f, snapshot.frameAt(43).composedPitchCents, 0.001f)
        assertEquals(70.7f, snapshot.frameAt(85).composedPitchCents, 0.001f)
        assertEquals(15.8f, snapshot.frameAt(86).composedPitchCents, 0.001f)
        assertEquals(
            snapshot.frameAt(86).composedPitchCents,
            snapshot.frameAt(86).composedPitchCentsDuplicate,
            0f
        )
    }

    @Test
    fun directPitchMissingSentinelGatesAllThreeNativeOutputValues() {
        val sentinel = VsmComposedNotePitchFrameBuilder.NATIVE_MISSING_DIRECT_PITCH
        val snapshot = VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 60,
            directPitchCentsByWindowFrame = floatArrayOf(sentinel, 0f),
            windowStartFrameIndex = 0L,
            providerPitchContributionCentsByFrame = floatArrayOf(900f, 25f)
        )

        val missing = snapshot.frameAt(0)
        assertEquals(sentinel.toRawBits(), missing.directPitchCents.toRawBits())
        assertEquals(sentinel.toRawBits(), missing.composedPitchCents.toRawBits())
        assertEquals(sentinel.toRawBits(), missing.composedPitchCentsDuplicate.toRawBits())

        // A valid DirectPitches sample does combine with the provider lane.
        assertEquals(-875f, snapshot.frameAt(1).composedPitchCents, 0f)
    }

    @Test
    fun diagnosticF0ViewPreservesMissingPitchFramesAsNull() {
        val sentinel = VsmComposedNotePitchFrameBuilder.NATIVE_MISSING_DIRECT_PITCH
        val snapshot = VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 69,
            directPitchCentsByWindowFrame = floatArrayOf(0f, sentinel, 1200f),
            windowStartFrameIndex = 0L,
            providerPitchContributionCentsByFrame = FloatArray(0)
        )
        val bounds = S5MegpoidFramePitchBounds(
            minimumPitchCents = 0f,
            maximumPitchCents = 1200f,
            minimumAllowedPitchCents = -3600f,
            maximumAllowedPitchCents = 1200f
        )

        assertEquals(listOf(440f, null, 880f), snapshot.copyFundamentalFrequencyHzByFrame(bounds))
        assertEquals(null, snapshot.fundamentalFrequencyHzAt(1, bounds))
        assertEquals(sentinel.toRawBits(), snapshot.copyComposedPitchCents()[1].toRawBits())
    }

    @Test
    fun convertsComposedPitchFramesToHzAfterNativeCallbackClamp() {
        val sentinel = VsmComposedNotePitchFrameBuilder.NATIVE_MISSING_DIRECT_PITCH
        val snapshot = VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 69,
            directPitchCentsByWindowFrame = floatArrayOf(0f, 1200f, -1200f, sentinel),
            windowStartFrameIndex = 0L,
            // A large contribution must not turn a missing DirectPitches frame into a voiced one.
            providerPitchContributionCentsByFrame = floatArrayOf(0f, 0f, 0f, 2400f)
        )

        val actual = snapshot.copyComposedFundamentalFrequencyHz()

        assertEquals(440f, actual[0], 1e-4f)
        assertEquals(880f, actual[1], 1e-3f)
        assertEquals(220f, actual[2], 1e-4f)
        assertEquals(
            S5MegpoidFramePitchConverter.fromPitchCents(-6900f),
            actual[3],
            0f
        )
        assertEquals(sentinel.toRawBits(), snapshot.copyComposedPitchCents()[3].toRawBits())
    }

    @Test
    fun composedPitchFrequencyConversionUsesModelPitchBounds() {
        val snapshot = VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 69,
            directPitchCentsByWindowFrame = floatArrayOf(-1200f, 0f),
            windowStartFrameIndex = 0L,
            providerPitchContributionCentsByFrame = FloatArray(0)
        )
        val modelBounds = S5MegpoidFramePitchBounds(
            minimumPitchCents = 0f,
            maximumPitchCents = 1200f,
            minimumAllowedPitchCents = -3600f,
            maximumAllowedPitchCents = 1200f
        )

        assertEquals(
            440f,
            snapshot.copyComposedFundamentalFrequencyHz(modelBounds)[0],
            1e-4f
        )
        assertEquals(
            440f,
            snapshot.copyComposedFundamentalFrequencyHz(modelBounds)[1],
            1e-4f
        )
    }

    @Test
    fun providerContributionOutsideItsGlobalFrameRangeIsZero() {
        val snapshot = VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 69,
            directPitchCentsByWindowFrame = floatArrayOf(25f, 25f, 25f),
            windowStartFrameIndex = 2L,
            providerPitchContributionCentsByFrame = floatArrayOf(100f, 200f)
        )

        // MIDI 69 base is zero cents; global frame 2 and 3 are past provider data.
        assertEquals(25f, snapshot.frameAt(0).composedPitchCents, 0f)
        assertEquals(25f, snapshot.frameAt(1).composedPitchCents, 0f)
        assertEquals(25f, snapshot.frameAt(2).composedPitchCents, 0f)
    }

    @Test
    fun negativeGlobalFrameAlsoUsesZeroProviderContribution() {
        val snapshot = VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 69,
            directPitchCentsByWindowFrame = floatArrayOf(10f, 20f),
            windowStartFrameIndex = -1L,
            providerPitchContributionCentsByFrame = floatArrayOf(50f, 100f)
        )

        // Negative indexes are out of range. The following frame 0 reads provider value 50.
        assertEquals(10f, snapshot.frameAt(0).composedPitchCents, 0f)
        assertEquals(70f, snapshot.frameAt(1).composedPitchCents, 0f)
    }


    @Test
    fun providerTrackCanRepresentAnExplicitNonzeroGlobalFrameOrigin() {
        val snapshot = VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 69,
            directPitchCentsByWindowFrame = floatArrayOf(10f, 20f),
            windowStartFrameIndex = 120L,
            providerPitchContributionCentsByFrame = floatArrayOf(2f, 3f),
            providerTrackStartFrameIndex = 120L
        )

        assertEquals(12f, snapshot.frameAt(0).composedPitchCents, 0f)
        assertEquals(23f, snapshot.frameAt(1).composedPitchCents, 0f)
    }

    @Test
    fun outputSnapshotOwnsEachLane() {
        val direct = floatArrayOf(10f, 20f)
        val snapshot = VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 69,
            directPitchCentsByWindowFrame = direct,
            windowStartFrameIndex = 0L,
            providerPitchContributionCentsByFrame = floatArrayOf(1f, 2f)
        )
        direct.fill(999f)
        val copied = snapshot.copyComposedPitchCents()
        copied.fill(-999f)

        assertEquals(11f, snapshot.frameAt(0).composedPitchCents, 0f)
        assertEquals(22f, snapshot.frameAt(1).composedPitchCents, 0f)
    }

    @Test
    fun rejectsFrameIndexOverflow() {
        assertThrows(ArithmeticException::class.java) {
            VsmComposedNotePitchFrameBuilder.build(
                noteMidiPitch = 60,
                directPitchCentsByWindowFrame = floatArrayOf(1f, 2f),
                windowStartFrameIndex = Long.MAX_VALUE,
                providerPitchContributionCentsByFrame = floatArrayOf()
            )
        }
    }
}
