package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameModelFrameExecutorTest {
    private fun model(): S5ApiFrameModelTreeIndex {
        val keys = S5ApiFrameModelPropertyKeys
        val json = """{
            "${keys.INITIAL_OPERATOR_BANK}":{
                "${S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY}":[2.0,3.0]
            },
            "${keys.PRE_STAGE_ENABLED}":false,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
            "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
            "${keys.STAGE_OBJECT_ARRAY}":[
                {
                    "${keys.STAGE_INNER_OPERATOR_BANK}":{
                        "${S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY}":[1.0,2.0]
                    },
                    "${keys.STAGE_TERMINAL_OPERATOR}":{
                        "${S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY}":[5.0,6.0]
                    }
                }
            ]
        }"""
        return S5ApiFrameModelTreeIndex.from(S5ApiFrameModelTreeTestFixture.parse(json))
    }


    private fun modelWithPreStage(): S5ApiFrameModelTreeIndex {
        val keys = S5ApiFrameModelPropertyKeys
        val payload = S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY
        val json = """{
            "${keys.INITIAL_OPERATOR_BANK}":{
                "$payload":[2.0,3.0]
            },
            "${keys.PRE_STAGE_ENABLED}":true,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":2,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":2,
            "${keys.AUXILIARY_HISTORY_MATRIX}":[1.0,2.0,5.0,6.0],
            "${keys.OPTIONAL_PRE_STAGE_OPERATOR}":{
                "$payload":[1.0,2.0,3.0,4.0,5.0,6.0]
            },
            "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
            "${keys.STAGE_OBJECT_ARRAY}":[
                {
                    "${keys.STAGE_INNER_OPERATOR_BANK}":{
                        "$payload":[1.0,2.0]
                    },
                    "${keys.STAGE_TERMINAL_OPERATOR}":{
                        "$payload":[5.0,6.0]
                    }
                }
            ]
        }"""
        return S5ApiFrameModelTreeIndex.from(S5ApiFrameModelTreeTestFixture.parse(json))
    }

    private fun layout() = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
        initialInputFeatureCount = 2,
        initialOperatorCount = 1,
        stageChannels = 1,
        stageInnerOperatorCount = 1,
        stageDelaySteps = intArrayOf(0)
    )

    private fun stagePlan(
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
    fun executesOneFrameFromRootInitialBankToFinalTerminalVector() {
        val model = model()
        val layout = layout()
        val workspace = layout.createWorkspace()
        val initialOperators = S5ApiFrameInitialOperatorBankLoader.load(
            modelTree = model,
            inputFeatures = 2,
            outputFeatures = 1,
            initialOperatorCount = 1,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        val plan = stagePlan(model, layout)

        val result = S5ApiFrameModelFrameExecutor.execute(
            modelTree = model,
            workspace = workspace,
            layout = layout,
            inputFrame = floatArrayOf(5f, 7f),
            initialOperators = initialOperators,
            stagePlans = listOf(plan),
            nativeMode = 1,
            finalActivationSelector = 1,
            initialTerminalOutput = floatArrayOf(0f, 0f)
        )

        assertArrayEquals(floatArrayOf(31f), result.copyInitialStageFrame(), 0f)
        assertEquals(1, result.stageSequence.stageCount)
        val terminalInput = S5ApiFrameMath.nativeStageActivation(31f)
        val expectedRaw = floatArrayOf(terminalInput * 5f, terminalInput * 6f)
        assertArrayEquals(expectedRaw, result.terminalSequence.copyRawOutput(), 0f)
        assertEquals(1L, workspace.cursor(0))
        assertEquals(1L, workspace.cursor(1))
    }

    @Test
    fun maintainsBothHistoryRingsAcrossConsecutiveFrameTicks() {
        val model = model()
        val layout = layout()
        val workspace = layout.createWorkspace()
        val initialOperators = S5ApiFrameInitialOperatorBankLoader.load(
            model, 2, 1, 1, S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        val plan = stagePlan(model, layout)

        val first = S5ApiFrameModelFrameExecutor.execute(
            model, workspace, layout, floatArrayOf(5f, 7f), initialOperators,
            listOf(plan), 1, 1, floatArrayOf(0f, 0f)
        )
        val second = S5ApiFrameModelFrameExecutor.execute(
            model, workspace, layout, floatArrayOf(1f, 2f), initialOperators,
            listOf(plan), 1, 1, floatArrayOf(0f, 0f)
        )

        assertArrayEquals(floatArrayOf(31f), first.copyInitialStageFrame(), 0f)
        assertArrayEquals(floatArrayOf(8f), second.copyInitialStageFrame(), 0f)
        assertEquals(2L, workspace.cursor(0))
        assertEquals(2L, workspace.cursor(1))
    }

    @Test
    fun rejectsMismatchedRootStageCountAndInitialOperatorGeometry() {
        val model = model()
        val layout = layout()
        val workspace = layout.createWorkspace()
        val operators = S5ApiFrameInitialOperatorBankLoader.load(
            model, 2, 1, 1, S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        val plan = stagePlan(model, layout)
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelFrameExecutor.execute(
                modelTree = model,
                workspace = workspace,
                layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
                    2, 1, 1, 1, intArrayOf(0, 0)
                ),
                inputFrame = floatArrayOf(1f, 2f),
                initialOperators = operators,
                stagePlans = listOf(plan),
                nativeMode = 1,
                finalActivationSelector = 1,
                initialTerminalOutput = floatArrayOf(0f, 0f)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelFrameExecutor.execute(
                modelTree = model,
                workspace = workspace,
                layout = layout,
                inputFrame = floatArrayOf(1f, 2f),
                initialOperators = emptyList(),
                stagePlans = listOf(plan),
                nativeMode = 1,
                finalActivationSelector = 1,
                initialTerminalOutput = floatArrayOf(0f, 0f)
            )
        }
    }

    @Test
    fun loadsModelHistoryAndPreStageProjectionIntoTheTerminalFramePath() {
        val model = modelWithPreStage()
        val history = S5ApiFrameParameterHistoryLoader.loadOrNull(model)!!
        val projection = S5ApiFramePreStageProjectionLoader.loadForFrame(
            modelTree = model,
            prefixFeatureCount = 1,
            parameterHistory = history,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )!!
        val layout = layout()
        val workspace = layout.createWorkspace()
        val initialOperators = S5ApiFrameInitialOperatorBankLoader.load(
            modelTree = model,
            inputFeatures = 2,
            outputFeatures = 1,
            initialOperatorCount = 1,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        val stagePlan = stagePlan(model, layout)

        val result = S5ApiFrameModelFrameExecutor.execute(
            modelTree = model,
            workspace = workspace,
            layout = layout,
            inputFrame = floatArrayOf(5f, 7f),
            initialOperators = initialOperators,
            stagePlans = listOf(stagePlan),
            nativeMode = 1,
            finalActivationSelector = 0,
            initialTerminalOutput = floatArrayOf(0f, 0f),
            preStageProjection = projection,
            preStagePrefixFeatures = floatArrayOf(10f),
            parameterHistory = history,
            parameterHistoryFrameIndex = 0,
            parameterHistoryParam8 = 1f,
            parameterHistoryParam9 = 0.5f
        )

        // History interpolation selects [3,4], so the pre-stage input is
        // [10,3,4]. Its [2][3] matrix contributes [28,79] after terminal
        // projection, before the final leaky-ReLU selector.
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
        assertEquals(2, history.frameCount)
        assertEquals(1L, workspace.cursor(0))
        assertEquals(1L, workspace.cursor(1))
    }


    @Test
    fun rejectsTerminalModeMismatchBeforeAdvancingEitherHistoryRing() {
        val model = model()
        val layout = layout()
        val workspace = layout.createWorkspace()
        val operators = S5ApiFrameInitialOperatorBankLoader.load(
            model, 2, 1, 1, S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        val plan = stagePlan(model, layout)

        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelFrameExecutor.execute(
                modelTree = model,
                workspace = workspace,
                layout = layout,
                inputFrame = floatArrayOf(5f, 7f),
                initialOperators = operators,
                stagePlans = listOf(plan),
                nativeMode = 0,
                finalActivationSelector = 1,
                initialTerminalOutput = floatArrayOf(0f, 0f)
            )
        }

        assertArrayEquals(longArrayOf(0L, 0L), workspace.copyCursors())
    }

    @Test
    fun rejectsBadSideInputSelectorCountBeforeAdvancingHistory() {
        val model = model()
        val layout = layout()
        val workspace = layout.createWorkspace()
        val operators = S5ApiFrameInitialOperatorBankLoader.load(
            model, 2, 1, 1, S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        val plan = stagePlan(model, layout)

        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelFrameExecutor.execute(
                modelTree = model,
                workspace = workspace,
                layout = layout,
                inputFrame = floatArrayOf(5f, 7f),
                initialOperators = operators,
                stagePlans = listOf(plan),
                nativeMode = 1,
                finalActivationSelector = 1,
                initialTerminalOutput = floatArrayOf(0f, 0f),
                sideInputRowIndicesByStage = listOf(intArrayOf(0))
            )
        }

        assertArrayEquals(longArrayOf(0L, 0L), workspace.copyCursors())
    }

}
