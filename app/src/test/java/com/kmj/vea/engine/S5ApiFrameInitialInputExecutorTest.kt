package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiFrameInitialInputExecutorTest {
    private fun modelTree(): S5ApiFrameModelTreeIndex {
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

    private fun layout() = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
        initialInputFeatureCount = 2,
        initialOperatorCount = 1,
        stageChannels = 1,
        stageInnerOperatorCount = 1,
        stageDelaySteps = intArrayOf(0)
    )

    @Test
    fun loadsInitialRootBankAndExecutesFirstHistoryProjection() {
        val model = modelTree()
        val layout = layout()
        val operators = S5ApiFrameInitialOperatorBankLoader.load(
            modelTree = model,
            inputFeatures = layout.ringSpecs[0].elementCount,
            outputFeatures = layout.ringSpecs[1].elementCount,
            initialOperatorCount = layout.initialOperatorCount,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        val workspace = layout.createWorkspace()

        val prepared = S5ApiFrameInitialInputExecutor.execute(
            workspace = workspace,
            layout = layout,
            inputFrame = floatArrayOf(5f, 7f),
            initialOperators = operators
        )

        assertEquals(1, operators.size)
        assertArrayEquals(floatArrayOf(31f), prepared, 0f)
        assertEquals(1L, workspace.cursor(0))
        // The initial executor writes ring 0 only. The stage sequence executor
        // appends this result to ring 1.
        assertEquals(0L, workspace.cursor(1))
    }

    @Test
    fun readsDelayedInputFramesInOperatorOrderAndAddsInitialResidual() {
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 2,
            initialOperatorCount = 2,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0)
        )
        val workspace = layout.createWorkspace()
        val operators = listOf(
            S5ApiFrameDenseVectorOperator(
                inputFeatures = 2,
                outputFeatures = 1,
                weights = floatArrayOf(2f, 4f),
                gemm = ReferenceS5MegpoidGemmKernel
            ),
            S5ApiFrameDenseVectorOperator(
                inputFeatures = 2,
                outputFeatures = 1,
                weights = floatArrayOf(1f, 3f),
                gemm = ReferenceS5MegpoidGemmKernel
            )
        )

        val first = S5ApiFrameInitialInputExecutor.execute(
            workspace, layout, floatArrayOf(5f, 7f), operators
        )
        val second = S5ApiFrameInitialInputExecutor.execute(
            workspace, layout, floatArrayOf(1f, 2f), operators,
            initialResidual = floatArrayOf(0.5f)
        )

        assertArrayEquals(floatArrayOf(38f + 0f), first, 0f)
        // Current frame: 2*1 + 4*2 = 10. Previous frame: 1*5 + 3*7 = 26.
        assertArrayEquals(floatArrayOf(36.5f), second, 0f)
        assertEquals(2L, workspace.cursor(0))
    }

    @Test
    fun composesInitialBankStageSequenceAndTerminalHeadFromOneModelTree() {
        val model = modelTree()
        val layout = layout()
        val workspace = layout.createWorkspace()
        val initialOperators = S5ApiFrameInitialOperatorBankLoader.load(
            modelTree = model,
            inputFeatures = 2,
            outputFeatures = 1,
            initialOperatorCount = 1,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        val prepared = S5ApiFrameInitialInputExecutor.execute(
            workspace = workspace,
            layout = layout,
            inputFrame = floatArrayOf(5f, 7f),
            initialOperators = initialOperators
        )
        val stagePlan = S5ApiFrameStageRuntimePlanLoader.load(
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

        val stageResult = S5ApiFrameStageSequenceExecutor.execute(
            workspace = workspace,
            layout = layout,
            preparedStageFrame = prepared,
            stagePlans = listOf(stagePlan.scratchPlan)
        )
        val terminal = S5ApiFrameTerminalSequenceExecutor.execute(
            stageSequence = stageResult,
            terminalOperators = listOf(stagePlan.terminalOperator),
            nativeMode = 1,
            finalActivationSelector = 1,
            initialOutputFrame = floatArrayOf(0f, 0f)
        )

        // Initial projection: [5,7] * [2,3] = 31.
        // Inner bank: [31] -> [31,62]. Only the first C value is stage-activated.
        // The terminal operator consumes that first C-wide slice for every output row.
        val terminalInput = S5ApiFrameMath.nativeStageActivation(31f)
        val rawExpected = floatArrayOf(terminalInput * 5f, terminalInput * 6f)
        assertArrayEquals(rawExpected, terminal.copyRawOutput(), 0f)
        assertEquals(1L, workspace.cursor(0))
        assertEquals(1L, workspace.cursor(1))
    }

    @Test
    fun rejectsMismatchedInputWidthOperatorCountAndOutputWidth() {
        val layout = layout()
        val workspace = layout.createWorkspace()
        val valid = listOf(
            S5ApiFrameDenseVectorOperator(
                inputFeatures = 2,
                outputFeatures = 1,
                weights = floatArrayOf(1f, 1f),
                gemm = ReferenceS5MegpoidGemmKernel
            )
        )

        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameInitialInputExecutor.execute(
                workspace, layout, floatArrayOf(1f), valid
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameInitialInputExecutor.execute(
                workspace, layout, floatArrayOf(1f, 1f), emptyList()
            )
        }
        val badOutput = listOf(
            S5ApiFrameDenseVectorOperator(
                inputFeatures = 2,
                outputFeatures = 2,
                weights = FloatArray(4) { 1f },
                gemm = ReferenceS5MegpoidGemmKernel
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameInitialInputExecutor.execute(
                workspace, layout, floatArrayOf(1f, 1f), badOutput
            )
        }
    }
}
