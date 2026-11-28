package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameStageSequenceExecutorTest {
    private fun plan(
        layout: S5ApiFrameHistoryWorkspaceLayout,
        stageIndex: Int,
        transform: (FloatArray, FloatArray) -> Unit
    ): S5ApiFrameStageScratchPlan = S5ApiFrameStageScratchPlan(
        historyRingIndex = layout.historyRingIndexForStage(stageIndex),
        channels = layout.ringSpecs[layout.historyRingIndexForStage(stageIndex)].elementCount,
        delayStep = layout.stageDelayStep(stageIndex),
        innerOperators = listOf(S5ApiFrameStageInnerOperator(transform))
    )

    @Test
    fun executesStagesInOrderAndCarriesFirstChannelsIntoNextHistoryRing() {
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 2,
            initialOperatorCount = 1,
            stageChannels = 2,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0, 0, 0)
        )
        val workspace = layout.createWorkspace()
        val plans = listOf(
            plan(layout, 0) { frame, scratch ->
                scratch[0] = frame[0] * 2f
                scratch[1] = frame[1] * 3f
                scratch[2] = 10f
                scratch[3] = 20f
            },
            plan(layout, 1) { frame, scratch ->
                scratch[0] = frame[0] + 1f
                scratch[1] = frame[1] + 2f
                scratch[2] = frame[0]
                scratch[3] = frame[1]
            },
            plan(layout, 2) { frame, scratch ->
                scratch[0] = frame[0] * 0.5f
                scratch[1] = frame[1] * 0.5f
                scratch[2] = frame[0]
                scratch[3] = frame[1]
            }
        )

        val result = S5ApiFrameStageSequenceExecutor.execute(
            workspace = workspace,
            layout = layout,
            preparedStageFrame = floatArrayOf(2f, 4f),
            stagePlans = plans
        )

        assertEquals(3, result.stageCount)
        val first = result.stageResult(0).copyActivatedScratch()
        val second = result.stageResult(1).copyActivatedScratch()
        val third = result.finalStageResult().copyActivatedScratch()

        assertArrayEquals(
            first.copyOfRange(0, 2),
            workspace.readDelayed(layout.historyRingIndexForStage(1), 0),
            0f
        )
        assertArrayEquals(
            second.copyOfRange(0, 2),
            workspace.readDelayed(layout.historyRingIndexForStage(2), 0),
            0f
        )
        assertEquals(1L, workspace.cursor(layout.historyRingIndexForStage(0)))
        assertEquals(1L, workspace.cursor(layout.historyRingIndexForStage(1)))
        assertEquals(1L, workspace.cursor(layout.historyRingIndexForStage(2)))
        assertEquals(4, result.finalStageResult().scratchWidth)
        assertEquals(
            S5ApiFrameMath.nativeStageActivation(
                result.finalStageResult().copyPreActivationScratch()[0]
            ),
            third[0],
            0f
        )
    }

    @Test
    fun validatesAllPlansBeforeMutatingWorkspace() {
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 1,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0, 2)
        )
        val workspace = layout.createWorkspace()
        val valid = plan(layout, 0) { _, _ -> }
        val invalid = S5ApiFrameStageScratchPlan(
            historyRingIndex = layout.historyRingIndexForStage(1),
            channels = 1,
            delayStep = 1,
            innerOperators = listOf(S5ApiFrameStageInnerOperator { _, _ -> })
        )

        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSequenceExecutor.execute(
                workspace,
                layout,
                floatArrayOf(3f),
                listOf(valid, invalid)
            )
        }
        assertArrayEquals(longArrayOf(0L, 0L, 0L), workspace.copyCursors())
    }

    @Test
    fun passesEachFramesParam5SideInputRowsToTheCorrespondingStage() {
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 1,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0)
        )
        val workspace = layout.createWorkspace()
        val side = S5ApiFrameStageSideInput.fromCompactNumericRows(
            compactRows = floatArrayOf(10f, 0f, 20f, 0f, 30f, 0f),
            featureWidth = 2,
            rowCount = 3
        )
        val plan = S5ApiFrameStageScratchPlan(
            historyRingIndex = layout.historyRingIndexForStage(0),
            channels = 1,
            delayStep = layout.stageDelayStep(0),
            innerOperators = listOf(S5ApiFrameStageInnerOperator { _, _ -> }),
            sideInputs = listOf(side)
        )
        val first = S5ApiFrameStageSequenceExecutor.execute(
            workspace, layout, floatArrayOf(1f), listOf(plan),
            sideInputRowIndicesByStage = listOf(intArrayOf(1))
        )
        val second = S5ApiFrameStageSequenceExecutor.execute(
            workspace, layout, floatArrayOf(2f), listOf(plan),
            sideInputRowIndicesByStage = listOf(intArrayOf(2))
        )
        assertArrayEquals(floatArrayOf(20f, 0f), first.finalStageResult().copyPreActivationScratch(), 0f)
        assertArrayEquals(floatArrayOf(30f, 0f), second.finalStageResult().copyPreActivationScratch(), 0f)
    }

    @Test
    fun rejectsWrongStageSideInputIndexCountsBeforeWorkspaceMutation() {
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 1,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0)
        )
        val workspace = layout.createWorkspace()
        val side = S5ApiFrameStageSideInput.fromCompactNumericRows(
            compactRows = floatArrayOf(5f, 0f),
            featureWidth = 2,
            rowCount = 1
        )
        val plan = S5ApiFrameStageScratchPlan(
            historyRingIndex = layout.historyRingIndexForStage(0),
            channels = 1,
            delayStep = layout.stageDelayStep(0),
            innerOperators = listOf(S5ApiFrameStageInnerOperator { _, _ -> }),
            sideInputs = listOf(side)
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSequenceExecutor.execute(
                workspace, layout, floatArrayOf(1f), listOf(plan)
            )
        }
        assertArrayEquals(longArrayOf(0L, 0L), workspace.copyCursors())
    }

    @Test
    fun rejectsWrongStageCountAndPreparedInputWidthBeforeAppending() {
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 2,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0)
        )
        val workspace = layout.createWorkspace()
        val onlyPlan = plan(layout, 0) { _, _ -> }

        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSequenceExecutor.execute(
                workspace, layout, floatArrayOf(1f, 2f), emptyList()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSequenceExecutor.execute(
                workspace, layout, floatArrayOf(1f, 2f), listOf(onlyPlan)
            )
        }
        assertArrayEquals(longArrayOf(0L, 0L), workspace.copyCursors())
    }

    @Test
    fun preservesWorkspaceHistoryAcrossSequentialFrames() {
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 1,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 2,
            stageDelaySteps = intArrayOf(1)
        )
        val workspace = layout.createWorkspace()
        val plans = listOf(
            S5ApiFrameStageScratchPlan(
                historyRingIndex = layout.historyRingIndexForStage(0),
                channels = 1,
                delayStep = 1,
                innerOperators = listOf(
                    S5ApiFrameStageInnerOperator { frame, scratch -> scratch[0] = frame[0] },
                    S5ApiFrameStageInnerOperator { frame, scratch -> scratch[0] += frame[0] }
                )
            )
        )

        S5ApiFrameStageSequenceExecutor.execute(
            workspace, layout, floatArrayOf(2f), plans
        )
        S5ApiFrameStageSequenceExecutor.execute(
            workspace, layout, floatArrayOf(4f), plans
        )

        val ring = layout.historyRingIndexForStage(0)
        assertEquals(2L, workspace.cursor(ring))
        assertEquals(2f, workspace.readDelayed(ring, 1)[0], 0f)
    }
}
