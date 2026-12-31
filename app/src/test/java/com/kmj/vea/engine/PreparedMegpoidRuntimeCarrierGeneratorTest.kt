package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PreparedMegpoidRuntimeCarrierGeneratorTest {
    private fun runtime(): PreparedMegpoidRuntime {
        val options = S5MegpoidRuntimeOptionsDescriptor(
            param0 = 217,
            param1 = 8,
            param2 = 5,
            param3 = 4,
            param4 = 32000,
            param5 = 4,
            param6 = 2,
            param13 = false,
            param14 = 0,
            param15 = 1,
            paramD00 = 4,
            paramD01 = true,
            paramD02 = 133.34,
            paramD03 = 25.0,
            paramD04 = true,
            paramD05 = 0.01,
            terminalSpectrumLogMagnitudePhase = true,
            carrierFusionEnabled = true,
            alternateTransitionEnabled = true,
            multipartThresholdModeEnabled = true,
            nearestPartMaskEnabled = false,
            partModulationIdentifier = null
        )
        // The pitch-control factory reads singerModel.tree for pitch_range,
        // and the excitation factory reads the nested S5API runtime-options
        // node for its model-owned FFT gate. Keep both real lookup paths present
        // while omitting unrelated tensor payloads from this focused fixture.
        val modelJson = """
            {
              "${S5MegpoidRuntimeModelPath.MODEL_CONTEXT_KEY}": {
                "${S5MegpoidRuntimeModelPath.RESIDUAL_RUNTIME_CONFIG_KEY}": {
                  "${S5MegpoidRuntimeModelPath.RUNTIME_OPTIONS_KEY}": {}
                }
              }
            }
        """.trimIndent()
        val singerModel = S5ModelArchiveMember(
            entryName = S5ModelArchive.AI_MEGPOID_MODEL,
            magic = "M9P",
            formatWord = 0L,
            encodedSizeBytes = 0,
            decodedJsonSizeBytes = modelJson.toByteArray().size,
            sha256 = "test",
            tree = S5ModelObjectTree.parseUtf8(modelJson)
        )
        val modelPackage = S5VoicebankModelPackage(
            voicebankId = "test",
            componentId = "test",
            models = S5ModelArchive(
                mapOf(S5ModelArchive.AI_MEGPOID_MODEL to singerModel)
            )
        )
        return PreparedMegpoidRuntime(
            modelPackage = modelPackage,
            namedLayerParameters = emptyList(),
            residualBlocks = emptyList(),
            runtimeOptions = options,
            inputSchedules = emptyList()
        )
    }

    private fun projectionStage() = S5MegpoidActiveMultipartProjectionStage.build(
        inputFeatures = 32,
        outputFeatures = 8,
        denseWeights = FloatArray(32 * 8),
        denseBias = FloatArray(8),
        inputScale = FloatArray(32) { 1f },
        inputBias = FloatArray(32)
    )

    private fun spectralOutputSession() : PreparedMegpoidSpectralOutputSession {
        val inputs = S5MegpoidOutputTransformInputs(
            outputSamplesAtRoot0C = 4,
            geometryAndFftSizeAtRoot04 = 8,
            floatParameterAtRoot10 = 0f,
            frameWindowCoreLengthAtRoot61C = 8,
            alternatingBinSignAtRoot620 = false,
            flagAtRoot1F74 = false,
            frameWindowShapeModeAtRoot3418 = 0,
            flagAtRoot1F75 = false
        )
        return PreparedMegpoidSpectralOutputSession(
            spectrumShape = S5MegpoidSpectrumOutputShape(fftSize = 8, complexBinCount = 5),
            outputSamples = 4,
            overlapAdd = inputs.createSpectralOverlapAdd()
        )
    }

    private fun carrierWorkspace() = S5MegpoidCarrierFusionWorkspace(
        S5MegpoidCarrierFusionBufferGeometry(
            inputFeatures = 32,
            carrierPositions = 8,
            spectrumBins = 5,
            historySlotsFromRoot181 = 1,
            historySlotsFromRoot182 = 0
        )
    )

    private fun sequenceOutput() = S5MegpoidSequenceTransitionOutput(
        features = FloatArray(32 * 8),
        channels = 32,
        positions = 8
    )

    @Test
    fun createsAnExplicitlySelectableNativeForwardRealFftKernelFromModelGeometry() {
        val runtime = runtime()
        val native = runtime.createNativeMegpoidForwardRealFftKernel()
        val portable = S5MegpoidForwardRealFft(8)
        val input = floatArrayOf(
            0.25f, -0.5f, 0.75f, -1f, 1.25f, -1.5f, 1.75f, -2f
        )

        assertEquals(8, native.fftSize)
        assertEquals(5, native.binCount)
        org.junit.Assert.assertArrayEquals(
            portable.transform(input),
            native.transform(input),
            1e-4f
        )
    }

    @Test
    fun wiresTheSelectedNativeForwardFftIntoThePitchPhaseSessionFactory() {
        val runtime = runtime()
        val nativeForward = runtime.createNativeMegpoidForwardRealFftKernel()
        val phaseConfiguration = S5MegpoidNativePhaseTransformStateConfiguration.build(
            S5MegpoidNativePhaseTransformConstructorArguments(
                frameSampleCount = 4,
                windowGeometry = 8,
                fftSize = 8,
                phaseScale = 32000f,
                windowCoreLength = 8,
                invertOddComplexBins = false,
                windowShapeMode = 0,
                interpolationShapeCount = 0,
                nextStateIndex = 0,
                recursiveFrequency = 0f,
                recursiveMode = 0
            )
        )

        val session = runtime.createNativeMegpoidPitchPhasePipelineSession(
            historyDelayFrames = 2,
            phaseTransformConfiguration = phaseConfiguration,
            forwardFftKernel = nativeForward
        )

        assertEquals(0L, session.processedFrameCount)
        assertEquals(0L, session.processedPhaseTransformFrameCount)
    }

    @Test
    fun createsSelectableNativeInverseRealFftKernelFromLoadedSpectrumGeometry() {
        val runtime = runtime()
        val native = runtime.createNativeMegpoidInverseRealFftKernel()
        val reference = S5MegpoidInverseRealFft(8)
        val spectrum = FloatArray(10).also { it[0] = 8f }

        assertEquals(8, native.fftSize)
        assertEquals(5, native.binCount)
        val actual = native.transform(spectrum)
        val expected = reference.transform(spectrum).map { it * 8f }.toFloatArray()
        org.junit.Assert.assertArrayEquals(expected, actual, 1.0e-4f)
    }

    @Test
    fun createsNativeInverseSelectedSpectralOutputSessionWithoutChangingDefaultFactory() {
        val runtime = runtime()
        val portableSession = runtime.createSpectralOutputSession()
        val nativeSession = runtime.createNativeMegpoidSpectralOutputSession()
        val spectrum = FloatArray(10).also { it[0] = 16f }

        assertEquals(0L, portableSession.processedFrameCount)
        assertEquals(0L, nativeSession.processedFrameCount)

        val output = nativeSession.processSpectrumFrame(spectrum)
        assertEquals(4, output.size)
        assertTrue(output.all { it.isFinite() })
        assertEquals(1L, nativeSession.processedFrameCount)
        assertEquals(0L, portableSession.processedFrameCount)
    }

    @Test
    fun rejectsWrongMultipartCountBeforeAdvancingCarrierGenerator() {
        val runtime = runtime()
        val sequence = sequenceOutput()
        val modulation = S5MegpoidMultipartOutputModulation(
            partCount = 3,
            positionCount = 5,
            phaseLocations = FloatArray(3 * 5),
            distances = FloatArray(3 * 5),
            gains = FloatArray(3 * 5) { 1f },
            rotationReal = FloatArray(3 * 5),
            nativeRotationSine = FloatArray(3 * 5)
        )
        val carrierWorkspace = carrierWorkspace()
        val carrierSpectrumSession = S5MegpoidCarrierSpectrumSession(
            fftSize = 8,
            hopSamples = 2,
            windowCoreLength = 8,
            windowShapeMode = 0,
            invertOddComplexBins = false
        )
        val spectralOutput = spectralOutputSession()

        assertThrows(IllegalArgumentException::class.java) {
            runtime.processActiveMultipartSequenceOutputFrameWithCarrierGeneratorToPcm(
                sequenceOutput = sequence,
                modulation = modulation,
                spectralOutputSession = spectralOutput,
                carrierWorkspace = carrierWorkspace,
                carrierSpectrumSession = carrierSpectrumSession,
                carrierScale = 1f,
                carrierAmplitude = 1f,
                projectionStage = projectionStage()
            )
        }

        assertEquals(0L, carrierSpectrumSession.processedFrameCount)
        assertEquals(0L, carrierSpectrumSession.logicalSampleCursor)
        assertEquals(0L, spectralOutput.processedFrameCount)
        assertEquals(0L, carrierWorkspace.historyFramesWritten)
    }

    @Test
    fun rejectsMalformedSequenceFeaturesBeforeAdvancingCarrierGenerator() {
        val runtime = runtime()
        val sequence = S5MegpoidSequenceTransitionOutput(
            features = FloatArray(32 * 8 - 1),
            channels = 32,
            positions = 8
        )
        val modulation = S5MegpoidMultipartOutputModulation(
            partCount = 4,
            positionCount = 5,
            phaseLocations = FloatArray(4 * 5),
            distances = FloatArray(4 * 5),
            gains = FloatArray(4 * 5) { 1f },
            rotationReal = FloatArray(4 * 5),
            nativeRotationSine = FloatArray(4 * 5)
        )
        val carrierWorkspace = carrierWorkspace()
        val carrierSpectrumSession = S5MegpoidCarrierSpectrumSession(
            fftSize = 8,
            hopSamples = 2,
            windowCoreLength = 8,
            windowShapeMode = 0,
            invertOddComplexBins = false
        )

        assertThrows(IllegalArgumentException::class.java) {
            runtime.processActiveMultipartSequenceOutputFrameWithCarrierGeneratorToPcm(
                sequenceOutput = sequence,
                modulation = modulation,
                spectralOutputSession = spectralOutputSession(),
                carrierWorkspace = carrierWorkspace,
                carrierSpectrumSession = carrierSpectrumSession,
                carrierScale = 1f,
                carrierAmplitude = 1f,
                projectionStage = projectionStage()
            )
        }

        assertEquals(0L, carrierSpectrumSession.processedFrameCount)
        assertEquals(0L, carrierSpectrumSession.logicalSampleCursor)
        assertEquals(0L, carrierWorkspace.historyFramesWritten)
    }

    @Test
    fun rejectsNonFiniteCarrierControlsBeforeAdvancingCarrierGenerator() {
        val runtime = runtime()
        val carrierSpectrumSession = S5MegpoidCarrierSpectrumSession(
            fftSize = 8,
            hopSamples = 2,
            windowCoreLength = 8,
            windowShapeMode = 0,
            invertOddComplexBins = false
        )
        val modulation = S5MegpoidMultipartOutputModulation(
            partCount = 4,
            positionCount = 5,
            phaseLocations = FloatArray(4 * 5),
            distances = FloatArray(4 * 5),
            gains = FloatArray(4 * 5) { 1f },
            rotationReal = FloatArray(4 * 5),
            nativeRotationSine = FloatArray(4 * 5)
        )

        assertThrows(IllegalArgumentException::class.java) {
            runtime.processActiveMultipartSequenceOutputFrameWithCarrierGeneratorToPcm(
                sequenceOutput = sequenceOutput(),
                modulation = modulation,
                spectralOutputSession = spectralOutputSession(),
                carrierWorkspace = carrierWorkspace(),
                carrierSpectrumSession = carrierSpectrumSession,
                carrierScale = Float.NaN,
                carrierAmplitude = 1f,
                projectionStage = projectionStage()
            )
        }

        assertEquals(0L, carrierSpectrumSession.processedFrameCount)
        assertEquals(0L, carrierSpectrumSession.logicalSampleCursor)
    }
}
