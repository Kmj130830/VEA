package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidForwardExcitationSessionTest {
    private fun generator(noise: () -> Float = { 0f }) = S5MegpoidExcitationGenerator(
        phaseScale = 32_000f,
        periodScale = 32_000f,
        sineDenominatorThreshold = 1.0e-6f,
        wrapPhase = true,
        gaussianNoise = noise
    )

    @Test
    fun appendsHopAndEmitsChronologicalWindowedFrameSpectrum() {
        val initialHistory = FloatArray(8) { it.toFloat() }
        val session = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            initialHistory = initialHistory
        )

        val spectrum = session.processFrame(
            targetF0 = 0f,
            targetNoiseGain = 0f,
            targetHarmonicGain = 0f
        )

        val expectedFrame = floatArrayOf(3f, 4f, 5f, 6f, 7f, 0f, 0f, 0f)
        assertArrayEquals(expectedFrame, session.copyHistoryOldestToNewest(), 0f)
        assertArrayEquals(S5MegpoidForwardRealFft(8).transform(expectedFrame), spectrum, 0f)
        assertEquals(1L, session.processedFrameCount)
    }

    @Test
    fun keepsChronologicalHistoryAcrossSequentialChunksAndRingWrap() {
        val session = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 1f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f }
        )

        repeat(3) {
            session.processFrame(
                targetF0 = 0f,
                targetNoiseGain = 1f,
                targetHarmonicGain = 0f
            )
        }

        // First chunk ramps noise gain from 0 to 2/3; following chunks start
        // from the previous target gain and remain at full noise gain. The
        // latest eight written samples remain chronological and independent
        // of the transform's delayed FFT read cursor.
        assertArrayEquals(
            floatArrayOf(1f / 3f, 2f / 3f, 1f, 1f, 1f, 1f, 1f, 1f),
            session.copyHistoryOldestToNewest(),
            1.0e-6f
        )
        assertEquals(3L, session.processedFrameCount)
    }

    @Test
    fun appliesTheCallerSuppliedWindowBeforeTheForwardTransform() {
        val initialHistory = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f)
        val window = floatArrayOf(1f, 0.5f, 0f, 0f, 0f, 0f, 0f, 0f)
        val session = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 8,
            hopSamples = 1,
            frameWindow = window,
            initialHistory = initialHistory
        )

        val spectrum = session.processFrame(0f, 0f, 0f)
        // The first old sample is overwritten by the zero-valued excitation;
        // chronological history then starts at original sample 2.
        val frame = floatArrayOf(2f, 3f, 4f, 5f, 6f, 7f, 8f, 0f)
        val windowed = FloatArray(8) { frame[it] * window[it] }
        assertArrayEquals(
            S5MegpoidForwardRealFft(8).transform(windowed),
            spectrum,
            0f
        )
    }

    @Test
    fun resetClearsFrameCounterAndRestoresSuppliedHistory() {
        val session = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 8,
            hopSamples = 2,
            frameWindow = FloatArray(8) { 1f }
        )
        session.processFrame(0f, 0f, 0f)
        assertEquals(1L, session.processedFrameCount)

        val resetHistory = FloatArray(8) { (it + 10).toFloat() }
        session.reset(initialPhase = 0.25f, initialHistory = resetHistory)

        assertEquals(0L, session.processedFrameCount)
        assertArrayEquals(resetHistory, session.copyHistoryOldestToNewest(), 0f)
    }

    @Test
    fun rejectsInvalidHopWindowHistoryAndFrameControls() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidForwardExcitationSession(
                excitationGenerator = generator(),
                fftSize = 8,
                hopSamples = 9,
                frameWindow = FloatArray(8) { 1f }
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidForwardExcitationSession(
                excitationGenerator = generator(),
                fftSize = 8,
                hopSamples = 2,
                frameWindow = FloatArray(7)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidForwardExcitationSession(
                excitationGenerator = generator(),
                fftSize = 8,
                hopSamples = 2,
                frameWindow = FloatArray(8),
                initialHistory = FloatArray(7)
            )
        }
        val session = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 8,
            hopSamples = 2,
            frameWindow = FloatArray(8) { 1f }
        )
        assertThrows(IllegalArgumentException::class.java) {
            session.processFrame(Float.NaN, 0f, 0f)
        }
        assertEquals(0L, session.processedFrameCount)
    }
    @Test
    fun nativeAlignmentUsesPowerOfTwoRingAndNegativeFrameReadCursor() {
        val session = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 2f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )

        assertEquals(16, session.historyCapacityForTesting)
        assertEquals(0L, session.writeCursorForTesting)
        assertEquals(-13L, session.readCursorForTesting)

        repeat(3) {
            val spectrum = session.processFrame(
                targetF0 = 0f,
                targetNoiseGain = 1f,
                targetHarmonicGain = 0f
            )
            assertArrayEquals(FloatArray(10), spectrum, 1e-6f)
        }

        val fourthSpectrum = session.processFrame(
            targetF0 = 0f,
            targetNoiseGain = 1f,
            targetHarmonicGain = 0f
        )
        val nativeAlignedFrame = floatArrayOf(
            0f, 0f, 0f, 0f,
            0f, 2f / 3f, 4f / 3f, 2f
        )
        assertArrayEquals(
            S5MegpoidForwardRealFft(8).transform(nativeAlignedFrame),
            fourthSpectrum,
            1e-5f
        )
        assertEquals(12L, session.writeCursorForTesting)
        assertEquals(-1L, session.readCursorForTesting)
    }

    @Test
    fun nativeAlignmentUsesMegpoid1024By320RingGeometryAndResetsCursors() {
        val session = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 1024,
            hopSamples = 320,
            frameWindow = FloatArray(1024) { 1f },
            nativeHistoryAlignment = true
        )

        assertEquals(4096, session.historyCapacityForTesting)
        assertEquals(-1792L, session.readCursorForTesting)

        session.processFrame(0f, 0f, 0f)
        session.reset()

        assertEquals(0L, session.writeCursorForTesting)
        assertEquals(-1792L, session.readCursorForTesting)
        assertEquals(0L, session.processedFrameCount)
    }

    @Test
    fun exposesExactGeneratedHopForProviderExcitationVectorCopy() {
        val session = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.25f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )

        session.processFrame(
            targetF0 = 0f,
            targetNoiseGain = 1f,
            targetHarmonicGain = 0f
        )

        val providerPayload = session.copyLastExcitationSamples()
        assertArrayEquals(floatArrayOf(0f, 1f / 12f, 1f / 6f), providerPayload, 1e-6f)
        assertEquals(3, providerPayload.size)

        providerPayload[0] = 99f
        assertEquals(0f, session.copyLastExcitationSamples()[0], 0f)

        session.reset()
        assertArrayEquals(FloatArray(3), session.copyLastExcitationSamples(), 0f)
    }

    @Test
    fun nativeFrameHelperUsesRecoveredDefaultExcitationGains() {
        val nativeSession = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.5f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )
        val referenceSession = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.5f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )

        val nativeSpectrum = nativeSession.processNativeFrame(targetF0 = 220f)
        val referenceSpectrum = referenceSession.processFrame(
            targetF0 = 220f,
            targetNoiseGain = 0.01f,
            targetHarmonicGain = 0.1f
        )

        assertArrayEquals(referenceSpectrum, nativeSpectrum, 0f)
        assertArrayEquals(
            referenceSession.copyLastExcitationSamples(),
            nativeSession.copyLastExcitationSamples(),
            0f
        )
    }

    @Test
    fun nativeMegpoidHopExposes320PhaseAndExcitationSamples() {
        val session = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 1024,
            hopSamples = 320,
            frameWindow = FloatArray(1024) { 1f },
            nativeHistoryAlignment = true
        )

        val frame = session.processNativeProviderFrame(targetF0 = 220f)

        assertEquals(320, frame.phaseTrajectorySamples.size)
        assertEquals(320, frame.providerExcitationSamples.size)
        assertArrayEquals(
            frame.phaseTrajectorySamples,
            session.copyLastPhaseTrajectorySamples(),
            0f
        )
        assertArrayEquals(
            frame.providerExcitationSamples,
            session.copyLastExcitationSamples(),
            0f
        )
        assertTrue(frame.phaseTrajectorySamples.all { it.isFinite() })
        assertTrue(frame.providerExcitationSamples.all { it.isFinite() })
    }

    @Test
    fun nativeFramePitchCentsUseA440AndRendererFrequencyBounds() {
        val converter = S5MegpoidFramePitchConverter

        assertEquals(440f, converter.fromPitchCents(0f, 80f, 1000f), 1e-4f)
        assertEquals(880f, converter.fromPitchCents(1200f, 80f, 1000f), 1e-3f)
        assertEquals(220f, converter.fromPitchCents(-1200f, 80f, 1000f), 1e-3f)

        // Native clamp is only applied at or above 40 Hz.
        assertEquals(100f, converter.fromPitchCents(-3600f, 100f, 500f), 1e-4f)
        assertEquals(27.5f, converter.fromPitchCents(-4800f, 100f, 500f), 1e-4f)
        assertEquals(500f, converter.fromPitchCents(2400f, 100f, 500f), 1e-3f)
    }

    @Test
    fun nativeFramePitchCentsAdapterFeedsConvertedFrequencyToExcitation() {
        val fromCents = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.5f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )
        val fromHz = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.5f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )

        val actual = fromCents.processNativeFrameFromPitchCents(
            pitchCents = 1200f,
            minimumFrequencyHz = 80f,
            maximumFrequencyHz = 1000f
        )
        val expected = fromHz.processNativeFrame(targetF0 = 880f)

        assertArrayEquals(expected, actual, 0f)
        assertArrayEquals(
            fromHz.copyLastExcitationSamples(),
            fromCents.copyLastExcitationSamples(),
            0f
        )
    }

    @Test
    fun nativeProviderFrameReturnsExactHopAndOneSidedComplexSpectrumTogether() {
        val session = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.25f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )

        val frame = session.processNativeProviderFrame(targetF0 = 0f)

        assertEquals(3, frame.providerExcitationSamples.size)
        assertEquals(10, frame.interleavedSpectrum!!.size)
        assertArrayEquals(
            floatArrayOf(0f, 0.00083333335f, 0.0016666667f),
            frame.providerExcitationSamples,
            1e-6f
        )
        assertArrayEquals(
            session.copyLastExcitationSamples(),
            frame.providerExcitationSamples,
            0f
        )
    }

    @Test
    fun nativeProviderFrameExposesPhaseTrajectorySeparatelyFromExcitationHop() {
        val session = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )

        val frame = session.processNativeProviderFrame(targetF0 = 1_000f)

        assertEquals(3, frame.phaseTrajectorySamples.size)
        assertEquals(3, frame.providerExcitationSamples.size)
        assertEquals(0f, frame.phaseTrajectorySamples[0], 0f)
        assertTrue(frame.phaseTrajectorySamples[1] > frame.phaseTrajectorySamples[0])
        assertTrue(frame.phaseTrajectorySamples[2] > frame.phaseTrajectorySamples[1])
        assertArrayEquals(
            frame.phaseTrajectorySamples,
            session.copyLastPhaseTrajectorySamples(),
            0f
        )

        frame.phaseTrajectorySamples[1] = -1f
        assertTrue(session.copyLastPhaseTrajectorySamples()[1] > 0f)

        session.reset()
        assertArrayEquals(FloatArray(3), session.copyLastPhaseTrajectorySamples(), 0f)
    }

    @Test
    fun nativeProviderFrameCanStartFromTheVsmPitchCentsValue() {
        val fromCents = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.5f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )
        val fromHz = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.5f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )

        val actual = fromCents.processNativeProviderFrameFromPitchCents(
            pitchCents = 1200f,
            minimumFrequencyHz = 80f,
            maximumFrequencyHz = 1000f
        )
        val expected = fromHz.processNativeProviderFrame(targetF0 = 880f)

        assertArrayEquals(expected.providerExcitationSamples, actual.providerExcitationSamples, 0f)
        assertArrayEquals(expected.interleavedSpectrum!!, actual.interleavedSpectrum!!, 0f)
    }

    @Test
    fun nativeExcitationConsumesComposedPitchWindowInSequentialFrameOrder() {
        val modelTree = S5ModelObjectTree.parseUtf8(
            """{
              "0f457de4deea73b586c1096a67f5043d": "2f9585e327df5df9eaffdbabc4b52d8b",
              "6b78ce9af1743762545fa180158733ea": {
                "151173e29449dcc9406d5b1a36650050": 1,
                "1982036396871edbf206dbde09710e55": {
                  "c141aee69982d610c6c43015916db111": -1049
                }
              }
            }"""
        )
        val modelBounds = S5MegpoidFramePitchBounds.fromModelTree(modelTree)
        val pitchWindow = VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 69,
            directPitchCentsByWindowFrame = floatArrayOf(0f, 1200f, -1200f),
            windowStartFrameIndex = 0L,
            providerPitchContributionCentsByFrame = FloatArray(0)
        )
        val fromComposedPitch = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.5f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true,
            framePitchBounds = modelBounds
        )
        val explicitFrames = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.5f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true,
            framePitchBounds = modelBounds
        )

        val actual = fromComposedPitch.processNativeProviderFramesFromComposedPitch(
            pitchWindow
        )
        val expected = listOf(440f, 880f, 240.05032f).map { targetF0 ->
            explicitFrames.processNativeProviderFrame(targetF0)
        }

        assertEquals(3, actual.size)
        assertEquals(3L, fromComposedPitch.processedFrameCount)
        for (frameIndex in actual.indices) {
            assertArrayEquals(
                expected[frameIndex].phaseTrajectorySamples,
                actual[frameIndex].phaseTrajectorySamples,
                0f
            )
            assertArrayEquals(
                expected[frameIndex].providerExcitationSamples,
                actual[frameIndex].providerExcitationSamples,
                0f
            )
            assertArrayEquals(
                expected[frameIndex].interleavedSpectrum!!,
                actual[frameIndex].interleavedSpectrum!!,
                0f
            )
        }
        assertArrayEquals(
            explicitFrames.copyHistoryOldestToNewest(),
            fromComposedPitch.copyHistoryOldestToNewest(),
            0f
        )
    }

    @Test
    fun composedPitchWindowAppliesRegionCallbackSentinelAndNanClamp() {
        val missing = VsmComposedNotePitchFrameBuilder.NATIVE_MISSING_DIRECT_PITCH
        val pitchWindow = VsmComposedNotePitchFrameBuilder.build(
            noteMidiPitch = 69,
            directPitchCentsByWindowFrame = floatArrayOf(missing, Float.NaN),
            windowStartFrameIndex = 0L,
            providerPitchContributionCentsByFrame = FloatArray(0)
        )
        val fromWindow = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.5f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )
        val explicit = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.5f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )

        val actual = fromWindow.processNativeProviderFramesFromComposedPitch(pitchWindow)
        val expected = List(2) {
            explicit.processNativeProviderFrameFromPitchCents(-6900f)
        }

        assertEquals(2, actual.size)
        for (frameIndex in actual.indices) {
            assertArrayEquals(
                expected[frameIndex].providerExcitationSamples,
                actual[frameIndex].providerExcitationSamples,
                0f
            )
            assertArrayEquals(
                expected[frameIndex].interleavedSpectrum!!,
                actual[frameIndex].interleavedSpectrum!!,
                0f
            )
        }
    }

    @Test
    fun nativePitchCentsOverloadsUseRecovered150To880HzFallback() {
        val lowPitchSession = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )
        val lowReferenceSession = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )
        assertArrayEquals(
            lowReferenceSession.processNativeFrame(150f),
            lowPitchSession.processNativeFrameFromPitchCents(-2400f),
            0f
        )

        val highPitchSession = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )
        val highReferenceSession = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )
        val highPitchOutput = highPitchSession.processNativeProviderFrameFromPitchCents(2400f)
        val highReferenceOutput = highReferenceSession.processNativeProviderFrame(880f)
        assertArrayEquals(highReferenceOutput.interleavedSpectrum!!, highPitchOutput.interleavedSpectrum!!, 0f)
        assertArrayEquals(
            highReferenceOutput.providerExcitationSamples,
            highPitchOutput.providerExcitationSamples,
            0f
        )
    }

    @Test
    fun nativeSessionUsesPitchBoundsLoadedFromVoicebankModelTree() {
        val modelTree = S5ModelObjectTree.parseUtf8(
            """{
              "0f457de4deea73b586c1096a67f5043d": "2f9585e327df5df9eaffdbabc4b52d8b",
              "6b78ce9af1743762545fa180158733ea": {
                "151173e29449dcc9406d5b1a36650050": 1,
                "1982036396871edbf206dbde09710e55": {
                  "c141aee69982d610c6c43015916db111": -1049
                }
              }
            }"""
        )
        val modelBounds = S5MegpoidFramePitchBounds.fromModelTree(modelTree)
        val modelBoundSession = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true,
            framePitchBounds = modelBounds
        )
        val explicitReference = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )

        val result = modelBoundSession.processNativeProviderFrameFromPitchCents(-2400f)
        val expectedSpectrum = explicitReference.processNativeProviderFrame(240.05032f)

        assertArrayEquals(expectedSpectrum.interleavedSpectrum!!, result.interleavedSpectrum!!, 1e-5f)
        assertArrayEquals(
            expectedSpectrum.providerExcitationSamples,
            result.providerExcitationSamples,
            1e-5f
        )
    }

    @Test
    fun nativeSkipGateStillGeneratesProviderHopAndAdvancesHistoryCursors() {
        val gate = S5MegpoidNativeFftGateState.normalMegpoidDefault(
            S5MegpoidNativeFftGateModelOptions(
                renderMode3400 = 4,
                flag8B9 = false,
                flag8BB = false
            )
        )
        val skipped = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.25f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true,
            nativeFftGateState = gate
        )
        val fullFft = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator { 0.25f },
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true
        )

        val skippedFrame = skipped.processNativeProviderFrame(targetF0 = 220f)
        val referenceFrame = fullFft.processNativeProviderFrame(targetF0 = 220f)

        assertTrue(skippedFrame.excitationFftSkipped)
        assertEquals(null, skippedFrame.interleavedSpectrum)
        assertArrayEquals(
            referenceFrame.phaseTrajectorySamples,
            skippedFrame.phaseTrajectorySamples,
            0f
        )
        assertArrayEquals(
            referenceFrame.providerExcitationSamples,
            skippedFrame.providerExcitationSamples,
            0f
        )
        assertArrayEquals(
            fullFft.copyLastPhaseTrajectorySamples(),
            skipped.copyLastPhaseTrajectorySamples(),
            0f
        )
        assertArrayEquals(
            fullFft.copyHistoryOldestToNewest(),
            skipped.copyHistoryOldestToNewest(),
            0f
        )
        assertEquals(fullFft.writeCursorForTesting, skipped.writeCursorForTesting)
        assertEquals(fullFft.readCursorForTesting, skipped.readCursorForTesting)
        assertEquals(fullFft.processedFrameCount, skipped.processedFrameCount)
    }

    @Test
    fun spectrumOnlyNativeMethodRejectsFramesWhoseNativeGateSkipsFft() {
        val session = S5MegpoidForwardExcitationSession(
            excitationGenerator = generator(),
            fftSize = 8,
            hopSamples = 3,
            frameWindow = FloatArray(8) { 1f },
            nativeHistoryAlignment = true,
            nativeFftGateState = S5MegpoidNativeFftGateState.normalMegpoidDefault(
                S5MegpoidNativeFftGateModelOptions(4, false, false)
            )
        )

        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            session.processNativeFrame(220f)
        }
    }

}
