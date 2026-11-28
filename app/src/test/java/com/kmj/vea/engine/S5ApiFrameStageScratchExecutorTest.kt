package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiFrameStageScratchExecutorTest {
    @Test
    fun executesDelayedOperatorsResidualIntermediateSideInputsThenFastTanh() {
        val workspace = S5ApiFrameHistoryWorkspace(
            listOf(S5ApiFrameHistoryRingSpec(elementCount = 1, slotStride = 1, historySlots = 8))
        )
        workspace.append(0, floatArrayOf(1f))
        workspace.append(0, floatArrayOf(2f))
        workspace.append(0, floatArrayOf(3f))

        val plan = S5ApiFrameStageScratchPlan(
            historyRingIndex = 0,
            channels = 1,
            delayStep = 2,
            innerOperators = listOf(
                S5ApiFrameStageInnerOperator { frame, scratch ->
                    scratch[0] += frame[0]
                },
                S5ApiFrameStageInnerOperator { frame, scratch ->
                    scratch[0] += frame[0]
                }
            ),
            residual = floatArrayOf(1f, 2f),
            intermediateInput = floatArrayOf(2f),
            intermediateOperator = S5ApiFrameStageIntermediateOperator { input, scratch ->
                scratch[0] += input[0] * 2f
                scratch[1] += input[0]
            },
            sideInputs = listOf(
                S5ApiFrameStageSideInput(
                    sourceRows = floatArrayOf(10f, 20f, 30f, 40f),
                    rowIndex = 1,
                    rowStrideElements = 2
                )
            )
        )

        val result = S5ApiFrameStageScratchExecutor.execute(workspace, plan)

        // History operators receive current frame 3 and frame 1 (step=2).
        assertArrayEquals(floatArrayOf(39f, 44f), result.copyPreActivationScratch(), 0f)
        assertArrayEquals(
            floatArrayOf(
                S5ApiFrameMath.nativeTanh(39f),
                S5ApiFrameMath.nativeTanh(44f)
            ),
            result.copyActivatedScratch(),
            0f
        )
        assertEquals(2, result.innerOperatorCount)
        assertEquals(1, result.sideInputCount)
        assertEquals(2, result.delayStep)
    }

    @Test
    fun absentResidualAndEmptyIntermediateInputAreSkipped() {
        val workspace = S5ApiFrameHistoryWorkspace(
            listOf(S5ApiFrameHistoryRingSpec(1, 1, 2))
        )
        workspace.append(0, floatArrayOf(5f))
        var intermediateCalls = 0
        val plan = S5ApiFrameStageScratchPlan(
            historyRingIndex = 0,
            channels = 1,
            delayStep = 1,
            innerOperators = listOf(
                S5ApiFrameStageInnerOperator { frame, scratch -> scratch[0] = frame[0] }
            ),
            residual = null,
            intermediateInput = FloatArray(0),
            intermediateOperator = S5ApiFrameStageIntermediateOperator { _, _ ->
                intermediateCalls++
            }
        )

        val result = S5ApiFrameStageScratchExecutor.execute(workspace, plan)

        assertEquals(0, intermediateCalls)
        assertArrayEquals(floatArrayOf(5f, 0f), result.copyPreActivationScratch(), 0f)
    }

    @Test
    fun rejectsStagePlanWithInvalidResidualOrMissingIntermediateOperator() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageScratchPlan(
                historyRingIndex = 0,
                channels = 1,
                delayStep = 1,
                innerOperators = emptyList(),
                residual = floatArrayOf(1f)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageScratchPlan(
                historyRingIndex = 0,
                channels = 1,
                delayStep = 1,
                innerOperators = emptyList(),
                intermediateInput = floatArrayOf(1f)
            )
        }
    }

    @Test
    fun preservesSignedNativeDelayStepInStagePlan() {
        val workspace = S5ApiFrameHistoryWorkspace(
            listOf(S5ApiFrameHistoryRingSpec(1, 1, 4))
        )
        repeat(4) { workspace.append(0, floatArrayOf((it + 1).toFloat())) }
        val result = S5ApiFrameStageScratchExecutor.execute(
            workspace,
            S5ApiFrameStageScratchPlan(
                historyRingIndex = 0,
                channels = 1,
                delayStep = -1,
                innerOperators = listOf(
                    S5ApiFrameStageInnerOperator { frame, scratch -> scratch[0] = frame[0] }
                )
            )
        )
        assertEquals(-1, result.delayStep)
        assertArrayEquals(floatArrayOf(S5ApiFrameMath.nativeTanh(3f), 0f),
            result.copyActivatedScratch(), 0f)
    }

    @Test
    fun rejectsNonFiniteOperatorOutputAndInvalidWorkspaceIndex() {
        val workspace = S5ApiFrameHistoryWorkspace(
            listOf(S5ApiFrameHistoryRingSpec(1, 1, 2))
        )
        workspace.append(0, floatArrayOf(1f))
        val badPlan = S5ApiFrameStageScratchPlan(
            historyRingIndex = 0,
            channels = 1,
            delayStep = 1,
            innerOperators = listOf(
                S5ApiFrameStageInnerOperator { _, scratch ->
                    scratch[0] = Float.NaN
                }
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageScratchExecutor.execute(workspace, badPlan)
        }

        val invalidIndexPlan = S5ApiFrameStageScratchPlan(
            historyRingIndex = 3,
            channels = 1,
            delayStep = 1,
            innerOperators = emptyList()
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageScratchExecutor.execute(workspace, invalidIndexPlan)
        }
    }

    @Test
    fun resultOwnsItsVectors() {
        val workspace = S5ApiFrameHistoryWorkspace(
            listOf(S5ApiFrameHistoryRingSpec(1, 1, 2))
        )
        workspace.append(0, floatArrayOf(2f))
        val result = S5ApiFrameStageScratchExecutor.execute(
            workspace,
            S5ApiFrameStageScratchPlan(
                historyRingIndex = 0,
                channels = 1,
                delayStep = 1,
                innerOperators = listOf(
                    S5ApiFrameStageInnerOperator { frame, scratch -> scratch[0] = frame[0] }
                )
            )
        )
        val copy = result.copyPreActivationScratch()
        copy[0] = -50f
        assertArrayEquals(floatArrayOf(2f, 0f), result.copyPreActivationScratch(), 0f)
        assertTrue(result.copyActivatedScratch().all { it.isFinite() })
    }
}
