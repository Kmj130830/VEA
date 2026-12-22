package com.kmj.vea.engine

import com.kmj.vea.data.PitchPoint
import com.kmj.vea.data.VeaClip
import com.kmj.vea.data.VeaNote
import com.kmj.vea.data.VeaProject
import com.kmj.vea.data.VeaTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidNativePitchPhasePipelineSessionTest {
    private fun pitchControlSession(): S5MegpoidNativePitchControlSession {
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
        val bounds = S5MegpoidFramePitchBounds(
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
            thetaHistory = S5MegpoidThetaCenterHistoryBuffer(historyDelayFrames = 1),
            pitchBounds = bounds
        )
    }

    private fun phaseTransformSession() =
        S5MegpoidNativePerStatePhaseTransformSession(
            configuration = S5MegpoidNativePhaseTransformStateConfiguration.build(
                S5MegpoidNativePhaseTransformConstructorArguments(
                    frameSampleCount = 4,
                    windowGeometry = 8,
                    fftSize = 8,
                    phaseScale = 32_000f,
                    windowCoreLength = 8,
                    invertOddComplexBins = true,
                    windowShapeMode = 0,
                    interpolationShapeCount = 0,
                    nextStateIndex = 0,
                    recursiveFrequency = 0f,
                    recursiveMode = 0
                )
            )
        )

    @Test
    fun forwardsTheSameFrameF0AndRawPhaseIntoThePerStateTransform() {
        val session = S5MegpoidNativePitchPhasePipelineSession(
            pitchControlSession = pitchControlSession(),
            phaseTransformSession = phaseTransformSession()
        )

        val result = session.processFrame(
            pitchCents = 0f,
            phaseHistoryFlagAt1F71 = true,
            phaseOverrideFlagAtDb2 = false,
            phaseTransformSelector = 3
        )

        assertEquals(440f, result.pitchControl.fundamentalFrequencyHz, 1e-4f)
        assertEquals(
            result.pitchControl.fundamentalFrequencyHz,
            result.phaseTransform!!.currentFrequencyHz,
            0f
        )
        assertEquals(4, result.pitchControl.rawPhaseTrack.frameSamples)
        assertEquals(
            result.pitchControl.rawPhaseTrack.frameSamples,
            result.phaseTransform!!.historyAppend.frameSampleCount
        )
        assertEquals(1L, session.processedFrameCount)
        assertEquals(5, result.phaseTransform!!.complexBinCount)
        assertTrue(result.phaseTransform!!.copyInterleavedSpectrum().all { it.isFinite() })
        assertTrue(result.pitchControl.delayedThetaAndF0.thetaCenterRadians.isFinite())
        assertFalse(result.phaseTransform!!.interpolatedFrame.recursive)
    }

    @Test
    fun derivesPhaseTrackAndB620GatesFromBoundVtb2Options() {
        val enabled = S5MegpoidNativePitchPhasePipelineSession(
            pitchControlSession = pitchControlSession(),
            phaseTransformSession = phaseTransformSession(),
            nativePhaseActivationFlags = S5MegpoidNativePhaseTrackActivationFlags(
                phaseTrackPathEnabled = true,
                phaseHistoryFlagAt1F71 = true
            )
        )
        val enabledFrame = enabled.processFrame(
            pitchCents = 0f,
            phaseOverrideFlagAtDb2 = false,
            phaseTransformSelector = 3
        )
        assertTrue(enabledFrame.pitchControl.rawPhaseTrack.phaseTrackingEnabled)
        assertTrue(enabledFrame.phaseTransform != null)
        assertEquals(1L, enabled.processedFrameCount)
        assertEquals(1L, enabled.processedPhaseTransformFrameCount)

        val disabled = S5MegpoidNativePitchPhasePipelineSession(
            pitchControlSession = pitchControlSession(),
            phaseTransformSession = phaseTransformSession(),
            nativePhaseActivationFlags = S5MegpoidNativePhaseTrackActivationFlags(
                phaseTrackPathEnabled = false,
                phaseHistoryFlagAt1F71 = false
            )
        )
        val disabledFrame = disabled.processFrame(
            pitchCents = 0f,
            phaseOverrideFlagAtDb2 = false,
            phaseTransformSelector = 3
        )
        assertFalse(disabledFrame.pitchControl.rawPhaseTrack.phaseTrackingEnabled)
        assertEquals(0f, disabledFrame.pitchControl.delayedThetaAndF0.thetaCenterRadians, 0f)
        assertEquals(440f, disabledFrame.pitchControl.delayedThetaAndF0.fundamentalFrequencyHz, 1e-4f)
        assertEquals(-1, disabledFrame.pitchControl.delayedThetaAndF0.writtenSlot)
        assertEquals(null, disabledFrame.phaseTransform)
        assertEquals(1L, disabled.processedFrameCount)
        assertEquals(0L, disabled.processedPhaseTransformFrameCount)
    }

    @Test
    fun rejectsPerFrameFlagsThatContradictBoundVtb2OptionsBeforeMutation() {
        val session = S5MegpoidNativePitchPhasePipelineSession(
            pitchControlSession = pitchControlSession(),
            phaseTransformSession = phaseTransformSession(),
            nativePhaseActivationFlags = S5MegpoidNativePhaseTrackActivationFlags(
                phaseTrackPathEnabled = false,
                phaseHistoryFlagAt1F71 = false
            )
        )

        assertThrows(IllegalArgumentException::class.java) {
            session.processFrame(
                pitchCents = 0f,
                phaseHistoryFlagAt1F71 = true,
                phaseOverrideFlagAtDb2 = false,
                phaseTransformSelector = 3,
                phaseTrackingEnabled = true
            )
        }
        assertEquals(0L, session.processedFrameCount)
        assertEquals(0L, session.processedPhaseTransformFrameCount)
    }

    @Test
    fun rejectsDifferentFrameHopsBeforeAnyFrameIsConsumed() {
        val pitch = pitchControlSession()
        val mismatchedPhase = S5MegpoidNativePerStatePhaseTransformSession(
            configuration = S5MegpoidNativePhaseTransformStateConfiguration.build(
                S5MegpoidNativePhaseTransformConstructorArguments(
                    frameSampleCount = 8,
                    windowGeometry = 8,
                    fftSize = 8,
                    phaseScale = 32_000f,
                    windowCoreLength = 8,
                    invertOddComplexBins = false,
                    windowShapeMode = 0,
                    interpolationShapeCount = 0,
                    nextStateIndex = 0,
                    recursiveFrequency = 0f,
                    recursiveMode = 0
                )
            )
        )

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePitchPhasePipelineSession(pitch, mismatchedPhase)
        }
        assertEquals(0L, pitch.processedFrameCount)
    }


    @Test
    fun bypassesPerStateTransformWhenNativeEnableFlagIsOff() {
        val session = S5MegpoidNativePitchPhasePipelineSession(
            pitchControlSession = pitchControlSession(),
            phaseTransformSession = phaseTransformSession()
        )

        val frame = session.processFrame(
            pitchCents = 0f,
            phaseHistoryFlagAt1F71 = false,
            phaseOverrideFlagAtDb2 = false,
            phaseTransformSelector = 3
        )

        assertEquals(440f, frame.pitchControl.fundamentalFrequencyHz, 1e-4f)
        assertEquals(null, frame.phaseTransform)
        assertEquals(1L, session.processedFrameCount)
        assertEquals(0L, session.processedPhaseTransformFrameCount)

        assertThrows(IllegalArgumentException::class.java) {
            session.processFrame(
                pitchCents = 100f,
                phaseHistoryFlagAt1F71 = true,
                phaseOverrideFlagAtDb2 = false,
                phaseTransformSelector = 3
            )
        }
        assertEquals(1L, session.processedFrameCount)
        assertEquals(0L, session.processedPhaseTransformFrameCount)
    }

    @Test
    fun typedNativeGateDistinguishesPhaseTrackingFromPerStateTransform() {
        val session = S5MegpoidNativePitchPhasePipelineSession(
            pitchControlSession = pitchControlSession(),
            phaseTransformSession = phaseTransformSession()
        )

        val ordinaryPhaseOnly = session.processFrame(
            pitchCents = 0f,
            phaseTrackGate = S5MegpoidNativePhaseTrackGate(
                enabledAt1F70 = true,
                phaseHistoryFlagAt1F71 = false,
                enabledAt1F72 = false,
                enabledAt1F73 = false
            ),
            phaseOverrideFlagAtDb2 = false,
            phaseTransformSelector = 3
        )
        assertTrue(ordinaryPhaseOnly.pitchControl.rawPhaseTrack.phaseTrackingEnabled)
        assertEquals(0, ordinaryPhaseOnly.pitchControl.delayedThetaAndF0.writtenSlot)
        assertEquals(null, ordinaryPhaseOnly.phaseTransform)

        session.reset()
        val disabled = session.processFrame(
            pitchCents = 0f,
            phaseTrackGate = S5MegpoidNativePhaseTrackGate.DISABLED,
            phaseOverrideFlagAtDb2 = false,
            phaseTransformSelector = 3
        )
        assertFalse(disabled.pitchControl.rawPhaseTrack.phaseTrackingEnabled)
        assertEquals(0f, disabled.pitchControl.delayedThetaAndF0.thetaCenterRadians, 0f)
        assertEquals(440f, disabled.pitchControl.delayedThetaAndF0.fundamentalFrequencyHz, 1e-4f)
        assertEquals(-1, disabled.pitchControl.delayedThetaAndF0.writtenSlot)
        assertEquals(null, disabled.phaseTransform)
    }

    @Test
    fun typedPlus1f71GateEnablesB620OnTheSameFrame() {
        val session = S5MegpoidNativePitchPhasePipelineSession(
            pitchControlSession = pitchControlSession(),
            phaseTransformSession = phaseTransformSession()
        )

        val frame = session.processFrame(
            pitchCents = 0f,
            phaseTrackGate = S5MegpoidNativePhaseTrackGate(
                enabledAt1F70 = false,
                phaseHistoryFlagAt1F71 = true,
                enabledAt1F72 = false,
                enabledAt1F73 = false
            ),
            phaseOverrideFlagAtDb2 = false,
            phaseTransformSelector = 3
        )

        assertTrue(frame.pitchControl.rawPhaseTrack.phaseTrackingEnabled)
        assertTrue(frame.phaseTransform != null)
        assertEquals(
            frame.pitchControl.fundamentalFrequencyHz,
            frame.phaseTransform!!.currentFrequencyHz,
            0f
        )
    }

    @Test
    fun resetClearsBothChildHistoriesAtTheSameBoundary() {
        val session = S5MegpoidNativePitchPhasePipelineSession(
            pitchControlSession = pitchControlSession(),
            phaseTransformSession = phaseTransformSession()
        )
        session.processFrame(0f, true, false, phaseTransformSelector = 3)
        session.processFrame(1200f, true, false, phaseTransformSelector = 3)
        assertEquals(2L, session.processedFrameCount)

        session.reset(
            excitationInitialPhaseRadians = 0.25f,
            rawPhaseInitialRadians = 0.5f,
            initialPreviousFrequencyHz = 330f
        )

        assertEquals(0L, session.processedFrameCount)
        val afterReset = session.processFrame(
            pitchCents = 0f,
            phaseHistoryFlagAt1F71 = true,
            phaseOverrideFlagAtDb2 = false,
            phaseTransformSelector = 3
        )
        assertEquals(1L, session.processedFrameCount)
        assertEquals(4, afterReset.phaseTransform!!.historyAppend.frameSampleCount)
    }

    private fun composedPitchWindow() =
        VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 69,
            directPitchCentsByWindowFrame = floatArrayOf(0f, 100f, -100f),
            windowStartFrameIndex = 0L,
            providerPitchContributionCentsByFrame = floatArrayOf(10f, 20f, 30f)
        )

    @Test
    fun processesComposedPitchWindowThroughPitchAndPhaseInFrameOrder() {
        val batchSession = S5MegpoidNativePitchPhasePipelineSession(
            pitchControlSession = pitchControlSession(),
            phaseTransformSession = phaseTransformSession()
        )
        val referenceSession = S5MegpoidNativePitchPhasePipelineSession(
            pitchControlSession = pitchControlSession(),
            phaseTransformSession = phaseTransformSession()
        )
        val pitchWindow = composedPitchWindow()
        val selectors = intArrayOf(3, 4, 3)

        val actual = batchSession.processComposedPitchWindow(
            pitchWindow = pitchWindow,
            phaseHistoryFlagAt1F71 = true,
            phaseOverrideFlagAtDb2 = false,
            phaseTransformSelectors = selectors
        )
        val expected = pitchWindow.frameCount.let { count ->
            List(count) { index ->
                referenceSession.processFrame(
                    pitchCents = pitchWindow.frameAt(index).composedPitchCents,
                    phaseHistoryFlagAt1F71 = true,
                    phaseOverrideFlagAtDb2 = false,
                    phaseTransformSelector = selectors[index]
                )
            }
        }

        assertEquals(pitchWindow.frameCount, actual.size)
        assertEquals(pitchWindow.frameCount, expected.size)
        for (index in actual.indices) {
            assertEquals(
                expected[index].pitchControl.clampedPitchCents,
                actual[index].pitchControl.clampedPitchCents,
                0f
            )
            assertEquals(
                expected[index].pitchControl.fundamentalFrequencyHz,
                actual[index].pitchControl.fundamentalFrequencyHz,
                0f
            )
            assertEquals(
                expected[index].phaseTransform!!.currentFrequencyHz,
                actual[index].phaseTransform!!.currentFrequencyHz,
                0f
            )
            org.junit.Assert.assertArrayEquals(
                expected[index].phaseTransform!!.copyInterleavedSpectrum(),
                actual[index].phaseTransform!!.copyInterleavedSpectrum(),
                0f
            )
        }
        assertEquals(3L, batchSession.processedFrameCount)
        assertEquals(3L, batchSession.processedPhaseTransformFrameCount)
    }

    @Test
    fun scheduledNotePitchPointsFlowThroughPitchAndPhaseFrames() {
        val track = VeaTrack(
            id = "pitch-track",
            name = "Pitch automation",
            clips = listOf(
                VeaClip(
                    id = "pitch-clip",
                    name = "Pitch curve",
                    startBar = 1,
                    lengthBars = 1,
                    notes = listOf(
                        VeaNote(
                            id = "bent-note",
                            startTick = 480,
                            lengthTick = 480,
                            pitch = 69,
                            lyric = "ら",
                            phoneme = "r a",
                            pitchPoints = listOf(
                                PitchPoint(0, -25),
                                PitchPoint(240, 45),
                                PitchPoint(480, -10)
                            )
                        )
                    )
                )
            )
        )
        val schedule = VsmMidiInputScheduler.schedule(VeaProject(bpm = 120), track)
        val scheduledNote = schedule.chunks.flatMap { it.noteStarts }.single()
        val pitchWindow = VsmComposedNotePitchFrameBuilder.buildForScheduledNote(
            note = scheduledNote,
            tempoMap = VsmTempoMap(),
            windowStartFrameIndex = 172L,
            frameCount = 87,
            providerPitchContributionCentsByFrame = FloatArray(260)
        )
        val modelBounds = S5MegpoidFramePitchBounds(
            minimumPitchCents = -1049f,
            maximumPitchCents = 1200f,
            minimumAllowedPitchCents = -3600f,
            maximumAllowedPitchCents = 1200f
        )
        val expectedF0 = pitchWindow.copyComposedFundamentalFrequencyHz(modelBounds)

        val session = S5MegpoidNativePitchPhasePipelineSession(
            pitchControlSession = pitchControlSession(),
            phaseTransformSession = phaseTransformSession()
        )
        val frames = session.processComposedPitchWindow(
            pitchWindow = pitchWindow,
            phaseHistoryFlagAt1F71 = true,
            phaseOverrideFlagAtDb2 = false,
            phaseTransformSelectors = IntArray(pitchWindow.frameCount) { 3 }
        )

        assertEquals(87, frames.size)
        assertEquals(-25f, frames.first().pitchControl.clampedPitchCents, 0f)
        assertEquals(45f, frames[43].pitchControl.clampedPitchCents, 0f)
        assertEquals(-10f, frames.last().pitchControl.clampedPitchCents, 0f)

        for (index in frames.indices) {
            assertEquals(expectedF0[index], frames[index].pitchControl.fundamentalFrequencyHz, 0f)
            assertEquals(
                frames[index].pitchControl.fundamentalFrequencyHz,
                frames[index].phaseTransform!!.currentFrequencyHz,
                0f
            )
        }
        assertEquals(87L, session.processedFrameCount)
        assertEquals(87L, session.processedPhaseTransformFrameCount)
    }

    @Test
    fun rejectsWrongSelectorCountBeforeMutatingAnyWindowState() {
        val session = S5MegpoidNativePitchPhasePipelineSession(
            pitchControlSession = pitchControlSession(),
            phaseTransformSession = phaseTransformSession()
        )

        assertThrows(IllegalArgumentException::class.java) {
            session.processComposedPitchWindow(
                pitchWindow = composedPitchWindow(),
                phaseHistoryFlagAt1F71 = true,
                phaseOverrideFlagAtDb2 = false,
                phaseTransformSelectors = intArrayOf(3, 4)
            )
        }

        assertEquals(0L, session.processedFrameCount)
        assertEquals(0L, session.processedPhaseTransformFrameCount)
    }

}
