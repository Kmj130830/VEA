package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiFrameModelFrameSessionTest {
    private fun layout() = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
        initialInputFeatureCount = 2,
        initialOperatorCount = 1,
        stageChannels = 1,
        stageInnerOperatorCount = 1,
        stageDelaySteps = intArrayOf(0)
    )

    private fun model(withPreStage: Boolean): S5ApiFrameModelTreeIndex {
        val keys = S5ApiFrameModelPropertyKeys
        val payload = S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY
        val preStageFields = if (withPreStage) {
            """
            "${keys.PRE_STAGE_ENABLED}":true,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":2,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":2,
            "${keys.AUXILIARY_HISTORY_MATRIX}":[1.0,2.0,5.0,6.0],
            "${keys.OPTIONAL_PRE_STAGE_OPERATOR}":{"$payload":[1.0,2.0,3.0,4.0,5.0,6.0]},
            """
        } else {
            """
            "${keys.PRE_STAGE_ENABLED}":false,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
            """
        }
        val json = """{
            "${keys.INITIAL_OPERATOR_BANK}":{"$payload":[2.0,3.0]},
            $preStageFields
            "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
            "${keys.STAGE_OBJECT_ARRAY}":[
                {
                    "${keys.STAGE_INNER_OPERATOR_BANK}":{"$payload":[1.0,2.0]},
                    "${keys.STAGE_TERMINAL_OPERATOR}":{"$payload":[5.0,6.0]}
                }
            ]
        }"""
        return S5ApiFrameModelTreeIndex.from(S5ApiFrameModelTreeTestFixture.parse(json))
    }

    private fun plan(
        model: S5ApiFrameModelTreeIndex,
        layout: S5ApiFrameHistoryWorkspaceLayout
    ) = S5ApiFrameStageRuntimePlanLoader.load(
        stage = model.stages.single(),
        historyRingIndex = layout.historyRingIndexForStage(0),
        channels = 1,
        delayStep = layout.stageDelayStep(0),
        innerOperatorCount = layout.stageInnerOperatorCount,
        timelineRowCount = 1,
        sideInputRanges = emptyList(),
        nativeMode = 1,
        finalOutputVectorWidth = model.finalOutputVectorWidth,
        storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
    )

    @Test
    fun acceptsPredecodedInitialOperatorsWithoutReadingRootWeightPayloadAgain() {
        val keys = S5ApiFrameModelPropertyKeys
        val payload = S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY
        val json = """{
            "${keys.INITIAL_OPERATOR_BANK}":{},
            "${keys.PRE_STAGE_ENABLED}":false,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
            "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
            "${keys.STAGE_OBJECT_ARRAY}":[{
                "${keys.STAGE_INNER_OPERATOR_BANK}":{"$payload":[1.0,2.0]},
                "${keys.STAGE_TERMINAL_OPERATOR}":{"$payload":[5.0,6.0]}
            }]
        }"""
        val model = S5ApiFrameModelTreeIndex.from(
            S5ApiFrameModelTreeTestFixture.parse(json)
        )
        val layout = layout()
        val preparedInitial = listOf(
            S5ApiFrameInputMajorDenseVectorOperator(
                inputFeatures = 2,
                outputFeatures = 1,
                weightsInputMajor = floatArrayOf(1f, 1f)
            )
        )

        val session = S5ApiFrameModelFrameSession.create(
            modelTree = model,
            layout = layout,
            stagePlans = listOf(plan(model, layout)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
            preparedInitialOperators = preparedInitial
        )

        val result = session.processFrame(
            inputFrame = floatArrayOf(5f, 7f),
            nativeMode = 1,
            finalActivationSelector = 1,
            initialTerminalOutput = floatArrayOf(0f, 0f)
        )
        assertArrayEquals(floatArrayOf(12f), result.copyInitialStageFrame(), 0f)
    }

    @Test
    fun preparesRootMatricesOnceAndKeepsHistoryAcrossFrameCalls() {
        val model = model(withPreStage = false)
        val layout = layout()
        val session = S5ApiFrameModelFrameSession.create(
            modelTree = model,
            layout = layout,
            stagePlans = listOf(plan(model, layout)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )

        assertEquals(2, session.initialInputFeatures)
        assertEquals(1, session.stageCount)

        val first = session.processFrame(
            inputFrame = floatArrayOf(5f, 7f),
            nativeMode = 1,
            finalActivationSelector = 1,
            initialTerminalOutput = floatArrayOf(0f, 0f)
        )
        val second = session.processFrame(
            inputFrame = floatArrayOf(1f, 2f),
            nativeMode = 1,
            finalActivationSelector = 1,
            initialTerminalOutput = floatArrayOf(0f, 0f)
        )

        assertArrayEquals(floatArrayOf(31f), first.copyInitialStageFrame(), 0f)
        assertArrayEquals(floatArrayOf(8f), second.copyInitialStageFrame(), 0f)
        assertEquals(2L, session.workspace.cursor(0))
        assertEquals(2L, session.workspace.cursor(1))
        assertEquals(null, first.copyPostProjectionOutput())
        assertEquals(null, second.copyPostProjectionOutput())

        session.resetHistory()
        assertArrayEquals(longArrayOf(0L, 0L), session.workspace.copyCursors())
    }

    @Test
    fun cachesDirectAuxiliaryHistoryAndPreStageProjectionForEachFrame() {
        val model = model(withPreStage = true)
        val layout = layout()
        val session = S5ApiFrameModelFrameSession.create(
            modelTree = model,
            layout = layout,
            stagePlans = listOf(plan(model, layout)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
            preStagePrefixFeatureCount = 1
        )

        val result = session.processFrame(
            inputFrame = floatArrayOf(5f, 7f),
            nativeMode = 1,
            finalActivationSelector = 0,
            initialTerminalOutput = floatArrayOf(0f, 0f),
            preStagePrefixFeatures = floatArrayOf(10f),
            parameterHistoryFrameIndex = 0,
            parameterHistoryParam8 = 1f,
            parameterHistoryParam9 = 0.5f
        )

        val terminalBase = S5ApiFrameMath.nativeStageActivation(31f)
        assertArrayEquals(
            floatArrayOf(terminalBase * 5f + 28f, terminalBase * 6f + 79f),
            result.terminalSequence.copyRawOutput(),
            1.0e-6f
        )
        assertArrayEquals(
            result.terminalSequence.copyRawOutput(),
            result.terminalSequence.copyActivatedOutput(),
            0f
        )
        assertEquals(1L, session.workspace.cursor(0))
        assertEquals(1L, session.workspace.cursor(1))
    }

    @Test
    fun requiresPrefixWidthWhenPreStageIsEnabledAndRejectsUnexpectedPrefixWhenDisabled() {
        val preStageModel = model(withPreStage = true)
        val preStageLayout = layout()
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelFrameSession.create(
                modelTree = preStageModel,
                layout = preStageLayout,
                stagePlans = listOf(plan(preStageModel, preStageLayout)),
                storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }

        val plainModel = model(withPreStage = false)
        val plainLayout = layout()
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelFrameSession.create(
                modelTree = plainModel,
                layout = plainLayout,
                stagePlans = listOf(plan(plainModel, plainLayout)),
                storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
                preStagePrefixFeatureCount = 1
            )
        }
    }

    @Test
    fun processesProjectedPhoneFeatureAndPitchTailThroughThePreparedFrameGraph() {
        val keys = S5ApiFrameModelPropertyKeys
        val payload = S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY
        val json = """{
            "${keys.INITIAL_OPERATOR_BANK}":{"$payload":[1.0,1.0,1.0,1.0,1.0,1.0,1.0]},
            "${keys.PRE_STAGE_ENABLED}":false,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
            "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
            "${keys.STAGE_OBJECT_ARRAY}":[
                {
                    "${keys.STAGE_INNER_OPERATOR_BANK}":{"$payload":[1.0,2.0]},
                    "${keys.STAGE_TERMINAL_OPERATOR}":{"$payload":[3.0,4.0]}
                }
            ]
        }"""
        val model = S5ApiFrameModelTreeIndex.from(S5ApiFrameModelTreeTestFixture.parse(json))
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 7,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0)
        )
        val session = S5ApiFrameModelFrameSession.create(
            modelTree = model,
            layout = layout,
            stagePlans = listOf(plan(model, layout)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        fun dense(weights: FloatArray) = S5ApiFrameDenseVectorOperator(
            inputFeatures = 2,
            outputFeatures = 2,
            weights = weights,
            gemm = ReferenceS5MegpoidGemmKernel
        )
        val chain = S5ApiFramePreProjectionChain(
            first = S5ApiFrameResidualProjection(
                operator = dense(floatArrayOf(1f, 0f, 0f, 1f)),
                residual = floatArrayOf(0f, 0f)
            ),
            second = S5ApiFrameResidualProjection(
                operator = dense(floatArrayOf(1f, 0f, 0f, 1f)),
                residual = floatArrayOf(0f, 0f)
            )
        )
        val base = floatArrayOf(0.25f, -0.75f)
        val frameMajorPitchDistribution = S5ApiFramePitchDistributionBuilder.buildFrameMajor(
            fundamentalFrequencyHzByFrame = floatArrayOf(200f),
            distributionWidth = 4,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 500f
        )
        val expectedPrepared = chain.buildFrameInputWithPitchDistribution(
            input = base,
            distributionWidth = 4,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 500f,
            fundamentalFrequencyHz = 200f,
            tailScale = 0.5f,
            appendScaleSentinel = true
        )
        assertEquals(7, expectedPrepared.size)

        val result = session.processProjectedFrameFromPitchMatrix(
            baseFrameFeatures = base,
            preProjectionChain = chain,
            frameMajorPitchDistribution = frameMajorPitchDistribution,
            pitchDistributionWidth = 4,
            pitchFrameIndex = 0,
            pitchTailScale = 0.5f,
            appendPitchScaleSentinel = true,
            nativeMode = 1,
            finalActivationSelector = 0,
            initialTerminalOutput = floatArrayOf(0f, 0f)
        )

        val initialValue = expectedPrepared.sum()
        assertArrayEquals(floatArrayOf(initialValue), result.copyInitialStageFrame(), 1.0e-6f)
        val activated = S5ApiFrameMath.nativeStageActivation(initialValue)
        assertArrayEquals(
            floatArrayOf(activated * 3f, activated * 4f),
            result.terminalSequence.copyActivatedOutput(),
            1.0e-6f
        )
        assertEquals(1L, session.workspace.cursor(0))
        assertEquals(1L, session.workspace.cursor(1))
    }



    @Test
    fun appliesOptionalFun180077520ProjectionAfterThePreparedFrameGraph() {
        val model = model(withPreStage = false)
        val layout = layout()
        val stack = S5ApiFrameProjectionStack(
            preOutputLayers = emptyList(),
            finalProjection = S5ApiFrameProjectionLayer(
                operator = S5ApiFrameDenseVectorOperator(
                    inputFeatures = 2,
                    outputFeatures = 1,
                    weights = floatArrayOf(2f, 3f),
                    gemm = ReferenceS5MegpoidGemmKernel
                ),
                bias = floatArrayOf(0.5f)
            ),
            hiddenActivation = S5ApiFrameHiddenActivation.LEAKY_RELU
        )
        val session = S5ApiFrameModelFrameSession.create(
            modelTree = model,
            layout = layout,
            stagePlans = listOf(plan(model, layout)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
            projectionStack = stack
        )

        val frame = session.processFrame(
            inputFrame = floatArrayOf(5f, 7f),
            nativeMode = 1,
            finalActivationSelector = 0,
            initialTerminalOutput = floatArrayOf(0f, 0f)
        )
        val nativeFrameVector = frame.terminalSequence.copyActivatedOutput()
        val expected = 2f * nativeFrameVector[0] +
            3f * nativeFrameVector[1] + 0.5f

        assertArrayEquals(floatArrayOf(expected), frame.copyPostProjectionOutput()!!, 0f)
        assertEquals(1, frame.copyPostProjectionOutput()!!.size)
    }

    @Test
    fun rejectsProjectionStackWithWrongInputWidthBeforeOpeningSession() {
        val model = model(withPreStage = false)
        val layout = layout()
        val wrongStack = S5ApiFrameProjectionStack(
            preOutputLayers = emptyList(),
            finalProjection = S5ApiFrameProjectionLayer(
                operator = S5ApiFrameDenseVectorOperator(
                    inputFeatures = 1,
                    outputFeatures = 1,
                    weights = floatArrayOf(1f),
                    gemm = ReferenceS5MegpoidGemmKernel
                )
            ),
            hiddenActivation = S5ApiFrameHiddenActivation.LEAKY_RELU
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelFrameSession.create(
                modelTree = model,
                layout = layout,
                stagePlans = listOf(plan(model, layout)),
                storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
                projectionStack = wrongStack
            )
        }
    }


    @Test
    fun processesNativeTimedPhoneInputsThroughWarmupLatencyAndOutputLoop() {
        val keys = S5ApiFrameModelPropertyKeys
        val payload = S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY
        val json = """{
            "${keys.INITIAL_OPERATOR_BANK}":{"$payload":[1.0,1.0,1.0,1.0,1.0,1.0]},
            "${keys.PRE_STAGE_ENABLED}":false,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
            "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
            "${keys.STAGE_OBJECT_ARRAY}":[{
                "${keys.STAGE_INNER_OPERATOR_BANK}":{"$payload":[1.0,2.0]},
                "${keys.STAGE_TERMINAL_OPERATOR}":{"$payload":[3.0,4.0]}
            }]
        }"""
        val model = S5ApiFrameModelTreeIndex.from(S5ApiFrameModelTreeTestFixture.parse(json))
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 6,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0)
        )
        val projectionStack = S5ApiFrameProjectionStack(
            preOutputLayers = emptyList(),
            finalProjection = S5ApiFrameProjectionLayer(
                operator = S5ApiFrameDenseVectorOperator(
                    inputFeatures = 2,
                    outputFeatures = 1,
                    weights = floatArrayOf(1f, 1f),
                    gemm = ReferenceS5MegpoidGemmKernel
                )
            ),
            hiddenActivation = S5ApiFrameHiddenActivation.LEAKY_RELU
        )
        val session = S5ApiFrameModelFrameSession.create(
            modelTree = model,
            layout = layout,
            stagePlans = listOf(plan(model, layout)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
            projectionStack = projectionStack
        )
        val eventFeatures = S5ApiDefaultPhoneFeatureMatrix(
            rowCount = 2,
            rowWidth = 2,
            values = floatArrayOf(0.25f, -0.75f, 0.5f, -0.25f)
        )
        val alignment = S5ApiTimedPhoneFrameAlignment(
            framePeriodSeconds = 0.01f,
            frameCount = 2,
            eventIndexByFrame = intArrayOf(0, 1),
            relativeStartSecondsByFrame = floatArrayOf(0f, 0.3f),
            eventDurationSecondsByFrame = floatArrayOf(0.3f, 0.5f),
            eventControlByFrame = floatArrayOf(-1f, 1f)
        )

        val result = session.processAlignedPhoneFrameBatchWithNativeTimingControls(
            eventFeatures = eventFeatures,
            frameAlignment = alignment,
            historyPrimeFrameCount = 1,
            outputLatencyFrameCount = 1,
            nativeMode = 1,
            finalActivationSelector = 0,
            initialTerminalOutput = floatArrayOf(0f, 0f)
        )

        assertEquals(1, result.historyPrimeFrameCount)
        assertEquals(1, result.outputLatencyFrameCount)
        assertEquals(2, result.frameCount)
        assertEquals(1, result.outputFeatures)
        // One warmup tick plus latency + two retained input ticks.
        assertEquals(4L, session.workspace.cursor(0))
        assertEquals(4L, session.workspace.cursor(1))
    }

    @Test
    fun streamsPrecomputedFrameMajorPitchRowsThroughOnePersistentSession() {
        val keys = S5ApiFrameModelPropertyKeys
        val payload = S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY
        val json = """{
            "${keys.INITIAL_OPERATOR_BANK}":{"$payload":[1.0,1.0,1.0,1.0,1.0,1.0,1.0]},
            "${keys.PRE_STAGE_ENABLED}":false,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
            "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
            "${keys.STAGE_OBJECT_ARRAY}":[{
                "${keys.STAGE_INNER_OPERATOR_BANK}":{"$payload":[1.0,2.0]},
                "${keys.STAGE_TERMINAL_OPERATOR}":{"$payload":[3.0,4.0]}
            }]
        }"""
        val model = S5ApiFrameModelTreeIndex.from(S5ApiFrameModelTreeTestFixture.parse(json))
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 7,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0)
        )
        val session = S5ApiFrameModelFrameSession.create(
            modelTree = model,
            layout = layout,
            stagePlans = listOf(plan(model, layout)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        fun denseIdentity() = S5ApiFrameDenseVectorOperator(
            inputFeatures = 2,
            outputFeatures = 2,
            weights = floatArrayOf(1f, 0f, 0f, 1f),
            gemm = ReferenceS5MegpoidGemmKernel
        )
        val chain = S5ApiFramePreProjectionChain(
            first = S5ApiFrameResidualProjection(denseIdentity(), floatArrayOf(0f, 0f)),
            second = S5ApiFrameResidualProjection(denseIdentity(), floatArrayOf(0f, 0f))
        )
        val pitchRows = S5ApiFramePitchDistributionBuilder.buildFrameMajor(
            fundamentalFrequencyHzByFrame = floatArrayOf(200f, 400f, 600f),
            distributionWidth = 4,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 500f
        )

        val first = session.processProjectedFrameFromPitchMatrix(
            baseFrameFeatures = floatArrayOf(0.25f, -0.75f),
            preProjectionChain = chain,
            frameMajorPitchDistribution = pitchRows,
            pitchDistributionWidth = 4,
            pitchFrameIndex = 0,
            pitchTailScale = 0.5f,
            appendPitchScaleSentinel = true,
            nativeMode = 1,
            finalActivationSelector = 0,
            initialTerminalOutput = floatArrayOf(0f, 0f)
        )
        val second = session.processProjectedFrameFromPitchMatrix(
            baseFrameFeatures = floatArrayOf(0.25f, -0.75f),
            preProjectionChain = chain,
            frameMajorPitchDistribution = pitchRows,
            pitchDistributionWidth = 4,
            pitchFrameIndex = 1,
            pitchTailScale = 0.5f,
            appendPitchScaleSentinel = true,
            nativeMode = 1,
            finalActivationSelector = 0,
            initialTerminalOutput = floatArrayOf(0f, 0f)
        )

        val firstTail = pitchRows.copyOfRange(0, 4)
        val secondTail = pitchRows.copyOfRange(4, 8)
        val firstExpected = chain.buildFrameInput(
            input = floatArrayOf(0.25f, -0.75f),
            frameTail = firstTail,
            tailScale = 0.5f,
            appendScaleSentinel = true
        ).sum()
        val secondExpected = chain.buildFrameInput(
            input = floatArrayOf(0.25f, -0.75f),
            frameTail = secondTail,
            tailScale = 0.5f,
            appendScaleSentinel = true
        ).sum()

        assertArrayEquals(floatArrayOf(firstExpected), first.copyInitialStageFrame(), 1.0e-6f)
        assertArrayEquals(floatArrayOf(secondExpected), second.copyInitialStageFrame(), 1.0e-6f)
        assertEquals(2L, session.workspace.cursor(0))
        assertEquals(2L, session.workspace.cursor(1))
    }


    @Test
    fun processesAlignedPhoneFeatureRowsAndMatchingPitchRowsByNativeFrameIndex() {
        val keys = S5ApiFrameModelPropertyKeys
        val payload = S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY
        val json = """{
            "${keys.INITIAL_OPERATOR_BANK}":{"$payload":[1.0,1.0,1.0,1.0,1.0,1.0,1.0]},
            "${keys.PRE_STAGE_ENABLED}":false,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
            "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
            "${keys.STAGE_OBJECT_ARRAY}":[{
                "${keys.STAGE_INNER_OPERATOR_BANK}":{"$payload":[1.0,2.0]},
                "${keys.STAGE_TERMINAL_OPERATOR}":{"$payload":[3.0,4.0]}
            }]
        }"""
        val model = S5ApiFrameModelTreeIndex.from(S5ApiFrameModelTreeTestFixture.parse(json))
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 7,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0)
        )
        val session = S5ApiFrameModelFrameSession.create(
            modelTree = model,
            layout = layout,
            stagePlans = listOf(plan(model, layout)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        val alignedPhoneFeatures = S5ApiFrameAlignedPhoneFeatureMatrix(
            frameCount = 2,
            featureWidth = 2,
            values = floatArrayOf(0.25f, -0.75f, 0.5f, -0.25f)
        )
        val alignment = S5ApiTimedPhoneFrameAlignment(
            framePeriodSeconds = 0.01f,
            frameCount = 2,
            eventIndexByFrame = intArrayOf(0, 1),
            relativeStartSecondsByFrame = floatArrayOf(0f, 0f),
            eventDurationSecondsByFrame = floatArrayOf(0.1f, 0.1f),
            eventControlByFrame = floatArrayOf(-1f, -1f)
        )
        fun denseIdentity() = S5ApiFrameDenseVectorOperator(
            inputFeatures = 2,
            outputFeatures = 2,
            weights = floatArrayOf(1f, 0f, 0f, 1f),
            gemm = ReferenceS5MegpoidGemmKernel
        )
        val chain = S5ApiFramePreProjectionChain(
            first = S5ApiFrameResidualProjection(denseIdentity(), floatArrayOf(0f, 0f)),
            second = S5ApiFrameResidualProjection(denseIdentity(), floatArrayOf(0f, 0f))
        )
        val pitchRows = S5ApiFramePitchDistributionBuilder.buildFrameMajor(
            fundamentalFrequencyHzByFrame = floatArrayOf(200f, 400f, 600f),
            distributionWidth = 4,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 500f
        )

        val pitchInputs = S5ApiFramePitchInputs(
            preparedEvents = listOf(
                VsmPhoneEvent(0.0, 0.01, "a", 0, 200f),
                VsmPhoneEvent(0.01, 0.02, "i", 0, 400f),
                VsmPhoneEvent(0.02, 0.03, "u", 0, 600f)
            ),
            fundamentalFrequencyHzByFrame = floatArrayOf(200f, 400f, 600f),
            gateByFrame = floatArrayOf(0.25f, 0.75f, 1f),
            gaussianDistributionByFrame = pitchRows,
            distributionWidth = 4
        )

        val first = session.processAlignedPhoneFrameWithPitchInputs(
            alignedPhoneFeatures = alignedPhoneFeatures,
            frameAlignment = alignment,
            frameIndex = 0,
            preProjectionChain = chain,
            pitchInputs = pitchInputs,
            appendPitchScaleSentinel = true,
            nativeMode = 1,
            finalActivationSelector = 0,
            initialTerminalOutput = floatArrayOf(0f, 0f)
        )
        val second = session.processAlignedPhoneFrameWithPitchInputs(
            alignedPhoneFeatures = alignedPhoneFeatures,
            frameAlignment = alignment,
            frameIndex = 1,
            preProjectionChain = chain,
            pitchInputs = pitchInputs,
            appendPitchScaleSentinel = true,
            nativeMode = 1,
            finalActivationSelector = 0,
            initialTerminalOutput = floatArrayOf(0f, 0f)
        )

        val expectedFirstInput = chain.buildFrameInput(
            input = alignedPhoneFeatures.frame(0),
            frameTail = pitchRows.copyOfRange(0, 4),
            tailScale = 0.25f,
            appendScaleSentinel = true
        )
        val expectedSecondInput = chain.buildFrameInput(
            input = alignedPhoneFeatures.frame(1),
            frameTail = pitchRows.copyOfRange(4, 8),
            tailScale = 0.75f,
            appendScaleSentinel = true
        )
        assertArrayEquals(floatArrayOf(expectedFirstInput.sum()), first.copyInitialStageFrame(), 1.0e-6f)
        assertArrayEquals(floatArrayOf(expectedSecondInput.sum()), second.copyInitialStageFrame(), 1.0e-6f)
        assertEquals(2L, session.workspace.cursor(0))
        assertEquals(2L, session.workspace.cursor(1))
    }

    @Test
    fun rejectsAlignedPhoneAndTimingMatricesWithDifferentFrameCounts() {
        val keys = S5ApiFrameModelPropertyKeys
        val payload = S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY
        val json = """{
            "${keys.INITIAL_OPERATOR_BANK}":{"$payload":[1.0,1.0,1.0,1.0,1.0,1.0,1.0]},
            "${keys.PRE_STAGE_ENABLED}":false,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
            "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
            "${keys.STAGE_OBJECT_ARRAY}":[{
                "${keys.STAGE_INNER_OPERATOR_BANK}":{"$payload":[1.0,2.0]},
                "${keys.STAGE_TERMINAL_OPERATOR}":{"$payload":[3.0,4.0]}
            }]
        }"""
        val model = S5ApiFrameModelTreeIndex.from(S5ApiFrameModelTreeTestFixture.parse(json))
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 7,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0)
        )
        val session = S5ApiFrameModelFrameSession.create(
            modelTree = model,
            layout = layout,
            stagePlans = listOf(plan(model, layout)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        val phoneFeatures = S5ApiFrameAlignedPhoneFeatureMatrix(
            frameCount = 2,
            featureWidth = 2,
            values = FloatArray(4)
        )
        val mismatchedAlignment = S5ApiTimedPhoneFrameAlignment(
            framePeriodSeconds = 0.01f,
            frameCount = 1,
            eventIndexByFrame = intArrayOf(0),
            relativeStartSecondsByFrame = floatArrayOf(0f),
            eventDurationSecondsByFrame = floatArrayOf(0.1f),
            eventControlByFrame = floatArrayOf(-1f)
        )
        assertThrows(IllegalArgumentException::class.java) {
            session.processAlignedPhoneFrame(
                alignedPhoneFeatures = phoneFeatures,
                frameAlignment = mismatchedAlignment,
                frameIndex = 0,
                preProjectionChain = S5ApiFramePreProjectionChain(
                    S5ApiFrameResidualProjection(
                        S5ApiFrameDenseVectorOperator(
                            2, 2, floatArrayOf(1f, 0f, 0f, 1f),
                            ReferenceS5MegpoidGemmKernel
                        ),
                        floatArrayOf(0f, 0f)
                    ),
                    S5ApiFrameResidualProjection(
                        S5ApiFrameDenseVectorOperator(
                            2, 2, floatArrayOf(1f, 0f, 0f, 1f),
                            ReferenceS5MegpoidGemmKernel
                        ),
                        floatArrayOf(0f, 0f)
                    )
                ),
                frameMajorPitchDistribution = FloatArray(4),
                pitchDistributionWidth = 4,
                pitchTailScale = 0.5f,
                appendPitchScaleSentinel = true,
                nativeMode = 1,
                finalActivationSelector = 0,
                initialTerminalOutput = floatArrayOf(0f, 0f)
            )
        }
        assertArrayEquals(longArrayOf(0L, 0L), session.workspace.copyCursors())
    }

    @Test
    fun runsNativeFrameHistoryPrimeLatencyAndTailClampInOneBatch() {
        val model = model(withPreStage = false)
        val layout = layout()
        val projection = S5ApiFrameProjectionStack(
            preOutputLayers = emptyList(),
            finalProjection = S5ApiFrameProjectionLayer(
                operator = S5ApiFrameDenseVectorOperator(
                    inputFeatures = 2,
                    outputFeatures = 1,
                    weights = floatArrayOf(1f, 0f),
                    gemm = ReferenceS5MegpoidGemmKernel
                )
            ),
            hiddenActivation = S5ApiFrameHiddenActivation.LEAKY_RELU
        )
        val session = S5ApiFrameModelFrameSession.create(
            modelTree = model,
            layout = layout,
            stagePlans = listOf(plan(model, layout)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
            projectionStack = projection
        )
        val inputFrames = S5ApiFrameAlignedPhoneFeatureMatrix(
            frameCount = 2,
            featureWidth = session.initialInputFeatures,
            values = floatArrayOf(1f, 2f, 3f, 4f)
        )

        val batch = session.processAlignedFrameBatch(
            preparedFrameInputs = inputFrames,
            historyPrimeFrameCount = 2,
            outputLatencyFrameCount = 1,
            nativeMode = 1,
            finalActivationSelector = 0,
            initialTerminalOutput = floatArrayOf(0f, 0f)
        )

        assertEquals(2, batch.historyPrimeFrameCount)
        assertEquals(1, batch.outputLatencyFrameCount)
        assertEquals(2, batch.frameCount)
        assertEquals(1, batch.outputFeatures)
        assertEquals(1, batch.copyFrame(0).size)
        assertEquals(2, batch.copyFrameMajor().size)
        assertEquals(5L, session.workspace.cursor(0))
        assertEquals(5L, session.workspace.cursor(1))
        // The latency flush clamps both trailing ticks to the last source row.
        val retainedInput = session.workspace.copyHistoryOldestToNewest(0)
        assertEquals(3f, retainedInput[0], 0f)
        assertEquals(4f, retainedInput[1], 0f)
        assertTrue(batch.copyFrameMajor().all { it.isFinite() })
    }

}
