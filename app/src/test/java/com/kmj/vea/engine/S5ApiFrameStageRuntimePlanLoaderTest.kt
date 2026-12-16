package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameStageRuntimePlanLoaderTest {
    private fun tree(): S5ApiFrameModelTreeIndex {
        val keys = S5ApiFrameModelPropertyKeys
        val json = """{
            "${keys.INITIAL_OPERATOR_BANK}":{},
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

    @Test
    fun buildsAndExecutesOneCompleteModelBackedStageToTerminalVector() {
        val model = tree()
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 1,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0)
        )
        val runtime = S5ApiFrameStageRuntimePlanLoader.load(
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

        assertEquals(0, runtime.stageIndex)
        assertEquals(1, runtime.scratchPlan.innerOperatorCount)
        assertEquals(0, runtime.scratchPlan.sideInputCount)

        val workspace = layout.createWorkspace()
        val frameResult = S5ApiFrameStageFrameExecutor.execute(
            workspace = workspace,
            layout = layout,
            preparedStageFrame = floatArrayOf(3f),
            runtimePlans = listOf(runtime),
            nativeMode = 1,
            finalActivationSelector = 1,
            initialOutputFrame = floatArrayOf(0f, 0f)
        )

        assertEquals(1, frameResult.stageSequence.stageCount)
        val terminal = frameResult.terminalSequence
        val activatedChannel = S5ApiFrameMath.nativeStageActivation(3f)
        val rawExpected = floatArrayOf(activatedChannel * 5f, activatedChannel * 6f)
        assertArrayEquals(rawExpected, terminal.copyRawOutput(), 0f)
        assertArrayEquals(
            floatArrayOf(
                S5ApiFrameMath.nativeTanh(rawExpected[0]),
                S5ApiFrameMath.nativeTanh(rawExpected[1])
            ),
            terminal.copyActivatedOutput(),
            0f
        )
        assertEquals(1L, workspace.cursor(layout.historyRingIndexForStage(0)))
    }

    @Test
    fun rejectsTerminalModeMismatchBeforeAdvancingFrameHistory() {
        val model = tree()
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 1,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0)
        )
        val runtime = S5ApiFrameStageRuntimePlanLoader.load(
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
        val workspace = layout.createWorkspace()

        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageFrameExecutor.execute(
                workspace = workspace,
                layout = layout,
                preparedStageFrame = floatArrayOf(3f),
                runtimePlans = listOf(runtime),
                nativeMode = 0,
                finalActivationSelector = 1,
                initialOutputFrame = floatArrayOf(0f, 0f)
            )
        }
        assertArrayEquals(longArrayOf(0L, 0L), workspace.copyCursors())
    }

    @Test
    fun rejectsIntermediateInputWhenStageHasNoSideInputMatrix() {
        val model = tree()
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageRuntimePlanLoader.load(
                stage = model.stages.single(),
                historyRingIndex = 1,
                channels = 1,
                delayStep = 0,
                innerOperatorCount = 1,
                timelineRowCount = 1,
                sideInputRanges = emptyList(),
                nativeMode = 1,
                finalOutputVectorWidth = 2,
                storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
                intermediateInput = floatArrayOf(1f)
            )
        }
    }

    @Test
    fun preservesTheExplicitF16RenderContextForInnerAndTerminalMatrices() {
        val model = tree()
        var encodedValues = 0
        val encoder = S5ApiBlockMatrixFloat16Encoder { value ->
            encodedValues++
            value.toInt().toShort()
        }
        val runtime = S5ApiFrameStageRuntimePlanLoader.load(
            stage = model.stages.single(),
            historyRingIndex = 1,
            channels = 1,
            delayStep = 0,
            innerOperatorCount = 1,
            timelineRowCount = 1,
            sideInputRanges = emptyList(),
            nativeMode = 0,
            finalOutputVectorWidth = 2,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT16,
            float16Encoder = encoder
        )
        assertEquals(4, encodedValues)
        assertEquals(1, runtime.scratchPlan.innerOperatorCount)
        assertEquals(S5ApiFrameStageTerminalDispatchMode.ACCUMULATE, runtime.terminalOperator.dispatchMode)
    }
}
