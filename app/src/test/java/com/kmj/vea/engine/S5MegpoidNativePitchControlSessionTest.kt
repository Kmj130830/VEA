package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidNativePitchControlSessionTest {
    private fun session(historyDelayFrames: Int = 1): S5MegpoidNativePitchControlSession {
        val excitation = S5MegpoidForwardExcitationSession(
            excitationGenerator = S5MegpoidExcitationGenerator(
                phaseScale = 32_000f,
                periodScale = 16_000f,
                sineDenominatorThreshold = Float.fromBits(0x358637bd),
                wrapPhase = true,
                gaussianNoise = { 0f }
            ),
            fftSize = 8,
            hopSamples = 4,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )
        val pitchBounds = S5MegpoidFramePitchBounds(
            minimumPitchCents = -1049f,
            maximumPitchCents = 1200f,
            minimumAllowedPitchCents = -3600f,
            maximumAllowedPitchCents = 1200f
        )
        return S5MegpoidNativePitchControlSession(
            excitationSession = excitation,
            phaseTrackAccumulator = S5MegpoidPhaseTrackAccumulator(
                frameSamples = 4,
                sampleRateHz = 32_000
            ),
            thetaHistory = S5MegpoidThetaCenterHistoryBuffer(historyDelayFrames),
            pitchBounds = pitchBounds
        )
    }

    @Test
    fun sendsOneConvertedF0ToExcitationAndRawPhaseBeforeDelayedSelection() {
        val session = session(historyDelayFrames = 1)

        val first = session.processFrame(
            pitchCents = 0f,
            phaseHistoryFlagAt1F71 = true,
            phaseOverrideFlagAtDb2 = false
        )
        assertEquals(1L, session.processedFrameCount)

        val second = session.processFrame(
            pitchCents = 1200f,
            phaseHistoryFlagAt1F71 = true,
            phaseOverrideFlagAtDb2 = false
        )

        assertEquals(440f, first.fundamentalFrequencyHz, 1e-5f)
        assertEquals(880f, second.fundamentalFrequencyHz, 1e-4f)
        assertEquals(4, first.excitation.providerExcitationSamples.size)
        assertEquals(4, second.excitation.providerExcitationSamples.size)
        assertEquals(2L, session.processedFrameCount)

        val referenceExcitation = S5MegpoidForwardExcitationSession(
            excitationGenerator = S5MegpoidExcitationGenerator(
                phaseScale = 32_000f,
                periodScale = 16_000f,
                sineDenominatorThreshold = Float.fromBits(0x358637bd),
                wrapPhase = true,
                gaussianNoise = { 0f }
            ),
            fftSize = 8,
            hopSamples = 4,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )
        val referenceFirst = referenceExcitation.processNativeProviderFrame(440f)
        val referenceSecond = referenceExcitation.processNativeProviderFrame(880f)
        assertArrayEquals(
            referenceFirst.providerExcitationSamples,
            first.excitation.providerExcitationSamples,
            0f
        )
        assertArrayEquals(
            referenceSecond.providerExcitationSamples,
            second.excitation.providerExcitationSamples,
            0f
        )
        assertArrayEquals(
            referenceFirst.phaseTrajectorySamples,
            first.excitation.phaseTrajectorySamples,
            0f
        )
        assertArrayEquals(
            referenceSecond.phaseTrajectorySamples,
            second.excitation.phaseTrajectorySamples,
            0f
        )

        // The enabled history mode intentionally selects theta one frame newer
        // than the F0 lane. The first F0 read comes from the zero-filled slot.
        assertEquals(first.rawPhaseTrack.rawThetaCenterRadians,
            first.delayedThetaAndF0.thetaCenterRadians, 0f)
        assertEquals(0f, first.delayedThetaAndF0.fundamentalFrequencyHz, 0f)
        assertEquals(second.rawPhaseTrack.rawThetaCenterRadians,
            second.delayedThetaAndF0.thetaCenterRadians, 0f)
        assertEquals(440f, second.delayedThetaAndF0.fundamentalFrequencyHz, 1e-5f)
        assertTrue(first.rawPhaseTrack.phaseTrackingEnabled)
        assertTrue(second.rawPhaseTrack.phaseTrackingEnabled)
    }

    @Test
    fun usesCallbackNanClampBeforeF0ConversionAndCanDisableRawPhaseAdvance() {
        val session = session(historyDelayFrames = 0)

        val frame = session.processFrame(
            pitchCents = Float.NaN,
            phaseHistoryFlagAt1F71 = false,
            phaseOverrideFlagAtDb2 = false,
            phaseTrackingEnabled = false
        )

        assertEquals(-6900f, frame.clampedPitchCents, 0f)
        assertEquals(
            S5MegpoidFramePitchConverter.fromPitchCents(-6900f,
                S5MegpoidFramePitchBounds(
                    minimumPitchCents = -1049f,
                    maximumPitchCents = 1200f,
                    minimumAllowedPitchCents = -3600f,
                    maximumAllowedPitchCents = 1200f
                )
            ),
            frame.fundamentalFrequencyHz,
            0f
        )
        assertFalse(frame.rawPhaseTrack.phaseTrackingEnabled)
        assertEquals(0f, frame.rawPhaseTrack.rawThetaCenterRadians, 0f)
        assertEquals(0f, frame.delayedThetaAndF0.thetaCenterRadians, 0f)
        assertEquals(frame.fundamentalFrequencyHz,
            frame.delayedThetaAndF0.fundamentalFrequencyHz, 0f)
    }

    @Test
    fun rejectsImpossibleDisabledPhaseModeBeforeAdvancingExcitationState() {
        val session = session(historyDelayFrames = 1)

        assertThrows(IllegalArgumentException::class.java) {
            session.processFrame(
                pitchCents = 0f,
                phaseHistoryFlagAt1F71 = true,
                phaseOverrideFlagAtDb2 = false,
                phaseTrackingEnabled = false
            )
        }
        assertEquals(0L, session.processedFrameCount)

        val valid = session.processFrame(
            pitchCents = 0f,
            phaseHistoryFlagAt1F71 = true,
            phaseOverrideFlagAtDb2 = false,
            phaseTrackingEnabled = true
        )
        assertEquals(1L, session.processedFrameCount)
        assertEquals(0f, valid.delayedThetaAndF0.fundamentalFrequencyHz, 0f)
        assertEquals(valid.rawPhaseTrack.rawThetaCenterRadians,
            valid.delayedThetaAndF0.thetaCenterRadians, 0f)
    }

    @Test
    fun consumesComposedNoteWindowSequentiallyIncludingMissingPitchSentinel() {
        val session = session(historyDelayFrames = 0)
        val sentinel = VsmComposedNotePitchFrameBuilder.NATIVE_MISSING_DIRECT_PITCH
        val pitchWindow = VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 69,
            directPitchCentsByWindowFrame = floatArrayOf(0f, 100f, sentinel),
            windowStartFrameIndex = 0L,
            providerPitchContributionCentsByFrame = floatArrayOf(0f, 25f, 50f)
        )

        val frames = session.processComposedPitchWindow(
            pitchWindow = pitchWindow,
            phaseHistoryFlagAt1F71 = false,
            phaseOverrideFlagAtDb2 = false
        )

        assertEquals(3, frames.size)
        assertEquals(440f, frames[0].fundamentalFrequencyHz, 1e-4f)
        assertEquals(
            S5MegpoidFramePitchConverter.fromPitchCents(125f,
                S5MegpoidFramePitchBounds(
                    minimumPitchCents = -1049f,
                    maximumPitchCents = 1200f,
                    minimumAllowedPitchCents = -3600f,
                    maximumAllowedPitchCents = 1200f
                )
            ),
            frames[1].fundamentalFrequencyHz,
            1e-4f
        )
        assertEquals(-6900f, frames[2].clampedPitchCents, 0f)
        assertEquals(
            S5MegpoidFramePitchConverter.fromPitchCents(-6900f,
                S5MegpoidFramePitchBounds(
                    minimumPitchCents = -1049f,
                    maximumPitchCents = 1200f,
                    minimumAllowedPitchCents = -3600f,
                    maximumAllowedPitchCents = 1200f
                )
            ),
            frames[2].fundamentalFrequencyHz,
            0f
        )
        assertEquals(3L, session.processedFrameCount)
        assertEquals(3L, session.processedFrameCount)
    }

    @Test
    fun resetClearsExcitationPhaseStateRawPhaseStateAndThetaHistoryTogether() {
        val session = session(historyDelayFrames = 1)
        session.processFrame(0f, true, false)
        session.processFrame(1200f, true, false)

        session.reset(
            excitationInitialPhaseRadians = 0.2f,
            rawPhaseInitialRadians = 0.5f,
            initialPreviousFrequencyHz = 330f
        )

        val afterReset = session.processFrame(0f, true, false)
        assertEquals(1L, session.processedFrameCount)
        val firstPhaseAfterReset = afterReset.rawPhaseTrack.copyPhaseTrackRadians()[0]
        val expectedFirstPhaseAfterReset = (
            0.5f +
                (330f * S5MegpoidPhaseTrackAccumulator.TWO_PI) / 32_000f
            ) % S5MegpoidPhaseTrackAccumulator.TWO_PI
        assertEquals(expectedFirstPhaseAfterReset, firstPhaseAfterReset, 1e-7f)
        assertEquals(0f, afterReset.delayedThetaAndF0.fundamentalFrequencyHz, 0f)
        assertEquals(afterReset.rawPhaseTrack.rawThetaCenterRadians,
            afterReset.delayedThetaAndF0.thetaCenterRadians, 0f)
    }
}
