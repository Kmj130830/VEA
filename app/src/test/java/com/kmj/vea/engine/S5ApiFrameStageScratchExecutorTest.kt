package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiFrameStageScratchExecutorTest {
    @Test
    fun executesDelayedOperatorsResidualIntermediateSideInputsThenStageActivation() {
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
                    featureWidth = 2,
                    rowCount = 2,
                    rowStrideElements = 2
                )
            )
        )

        val result = S5ApiFrameStageScratchExecutor.execute(
            workspace = workspace,
            plan = plan,
            sideInputRowIndices = intArrayOf(1)
        )

        // History operators receive current frame 3 and frame 1 (step=2).
        assertArrayEquals(floatArrayOf(39f, 44f), result.copyPreActivationScratch(), 0f)
        // Only the first C=1 values receive the stage activation.
        assertArrayEquals(
            floatArrayOf(S5ApiFrameMath.nativeStageActivation(39f), 44f),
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
    fun rejectsNegativeStageDelayInExecutionPlan() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageScratchPlan(
                historyRingIndex = 0,
                channels = 1,
                delayStep = -1,
                innerOperators = emptyList()
            )
        }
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
    fun executesStageChainAndWritesFirstChannelsToTheNextHistoryRing() {
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 2,
            initialOperatorCount = 1,
            stageChannels = 2,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0, 0)
        )
        val workspace = layout.createWorkspace()
        layout.appendInitialStageInput(workspace, floatArrayOf(1f, 2f))

        val first = S5ApiFrameStageScratchExecutor.executeAndAdvanceHistory(
            workspace,
            layout,
            stageIndex = 0,
            plan = S5ApiFrameStageScratchPlan(
                historyRingIndex = layout.historyRingIndexForStage(0),
                channels = 2,
                delayStep = layout.stageDelayStep(0),
                innerOperators = listOf(
                    S5ApiFrameStageInnerOperator { frame, scratch ->
                        scratch[0] = frame[0] * 2f
                        scratch[1] = frame[1] * 3f
                        scratch[2] = 100f
                        scratch[3] = 200f
                    }
                )
            )
        )
        assertArrayEquals(
            first.copyActivatedScratch().copyOfRange(0, 2),
            workspace.readDelayed(layout.historyRingIndexForStage(1), 0),
            0f
        )

        val second = S5ApiFrameStageScratchExecutor.executeAndAdvanceHistory(
            workspace,
            layout,
            stageIndex = 1,
            plan = S5ApiFrameStageScratchPlan(
                historyRingIndex = layout.historyRingIndexForStage(1),
                channels = 2,
                delayStep = layout.stageDelayStep(1),
                innerOperators = listOf(
                    S5ApiFrameStageInnerOperator { frame, scratch ->
                        scratch[0] = frame[0]
                        scratch[1] = frame[1]
                    }
                )
            )
        )
        assertEquals(4, second.scratchWidth)
        assertEquals(null, layout.outputHistoryRingIndexAfterStage(1))
    }

    @Test
    fun rejectsStageExecutionWhenLayoutAndPlanDoNotMatch() {
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 1,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0)
        )
        val workspace = layout.createWorkspace()
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageScratchExecutor.executeAndAdvanceHistory(
                workspace,
                layout,
                stageIndex = 0,
                plan = S5ApiFrameStageScratchPlan(
                    historyRingIndex = 0,
                    channels = 1,
                    delayStep = 0,
                    innerOperators = listOf(S5ApiFrameStageInnerOperator { _, _ -> })
                )
            )
        }
    }

    @Test
    fun validatesNativeSideInputWidthRowCountAndStorage() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSideInput(
                sourceRows = floatArrayOf(1f, 2f),
                featureWidth = 2,
                rowCount = 1,
                rowStrideElements = 2
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSideInput(
                sourceRows = floatArrayOf(1f, 2f),
                featureWidth = 3,
                rowCount = 1,
                rowStrideElements = 2
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSideInput(
                sourceRows = floatArrayOf(1f, 2f, 3f),
                featureWidth = 2,
                rowCount = 2,
                rowStrideElements = 2
            )
        }
    }

    @Test
    fun stageActivationMatchesNativeSigmoidTimesTanhAndKeepsTailLinear() {
        assertEquals(
            1f / (S5ApiFrameMath.nativeFastExp(-2f) + 1f) *
                S5ApiFrameMath.nativeTanh(2f),
            S5ApiFrameMath.nativeStageActivation(2f),
            0f
        )
        val workspace = S5ApiFrameHistoryWorkspace(
            listOf(S5ApiFrameHistoryRingSpec(1, 1, 2))
        )
        workspace.append(0, floatArrayOf(3f))
        val result = S5ApiFrameStageScratchExecutor.execute(
            workspace,
            S5ApiFrameStageScratchPlan(
                historyRingIndex = 0,
                channels = 1,
                delayStep = 1,
                innerOperators = listOf(
                    S5ApiFrameStageInnerOperator { _, scratch ->
                        scratch[0] = 2f
                        scratch[1] = -3f
                    }
                )
            )
        )
        assertArrayEquals(floatArrayOf(2f, -3f), result.copyPreActivationScratch(), 0f)
        assertArrayEquals(
            floatArrayOf(S5ApiFrameMath.nativeStageActivation(2f), -3f),
            result.copyActivatedScratch(),
            0f
        )
    }

    @Test
    fun numericSideInputRowsArePaddedToEightFloatStride() {
        val compact = FloatArray(3 * 10) { (it + 1).toFloat() }
        val sideInput = S5ApiFrameStageSideInput.fromCompactNumericRows(
            compactRows = compact,
            featureWidth = 10,
            rowCount = 3,
            rowIndex = 1
        )
        val destination = FloatArray(10)
        sideInput.addTo(destination, rowIndex = 1)

        assertArrayEquals(
            FloatArray(10) { index -> (11 + index).toFloat() },
            destination,
            0f
        )
    }

    @Test
    fun numericSideInputBuilderHandlesAlreadyAlignedAndOneElementRows() {
        val aligned = S5ApiFrameStageSideInput.fromCompactNumericRows(
            compactRows = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f),
            featureWidth = 8,
            rowCount = 1,
            rowIndex = 0
        )
        val alignedOutput = FloatArray(8)
        aligned.addTo(alignedOutput, rowIndex = 0)
        assertArrayEquals(floatArrayOf(1f,2f,3f,4f,5f,6f,7f,8f), alignedOutput, 0f)

        val single = S5ApiFrameStageSideInput.fromCompactNumericRows(
            compactRows = floatArrayOf(9f, 10f),
            featureWidth = 1,
            rowCount = 2,
            rowIndex = 1
        )
        val singleOutput = FloatArray(1)
        single.addTo(singleOutput, rowIndex = 1)
        assertArrayEquals(floatArrayOf(10f), singleOutput, 0f)
    }

    @Test
    fun numericDoubleRowsUseNativeFloat32ConversionAndPaddedStride() {
        val sideInput = S5ApiFrameStageSideInput.fromCompactNumericRows(
            compactRows = doubleArrayOf(1.25, 2.5, 3.75, 4.125),
            featureWidth = 2,
            rowCount = 2,
            rowIndex = 1
        )
        val output = FloatArray(2)
        sideInput.addTo(output, rowIndex = 1)
        assertArrayEquals(floatArrayOf(3.75f, 4.125f), output, 0f)

        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSideInput.fromCompactNumericRows(
                compactRows = doubleArrayOf(Double.NaN),
                featureWidth = 1,
                rowCount = 1,
                rowIndex = 0
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSideInput.fromCompactNumericRows(
                compactRows = doubleArrayOf(Double.MAX_VALUE),
                featureWidth = 1,
                rowCount = 1,
                rowIndex = 0
            )
        }
    }

    @Test
    fun rejectsMalformedCompactSideInputDimensions() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSideInput.fromCompactNumericRows(
                compactRows = floatArrayOf(1f, 2f, 3f),
                featureWidth = 2,
                rowCount = 2,
                rowIndex = 0
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageSideInput.fromCompactNumericRows(
                compactRows = floatArrayOf(1f),
                featureWidth = 1,
                rowCount = 1,
                rowIndex = 1
            )
        }
    }

    @Test
    fun frameSideInputRowIndexIsSuppliedPerExecution() {
        val workspace = S5ApiFrameHistoryWorkspace(
            listOf(S5ApiFrameHistoryRingSpec(1, 1, 2))
        )
        val side = S5ApiFrameStageSideInput.fromCompactNumericRows(
            compactRows = floatArrayOf(1f, 10f, 2f, 20f, 3f, 30f),
            featureWidth = 2,
            rowCount = 3
        )
        val plan = S5ApiFrameStageScratchPlan(
            historyRingIndex = 0,
            channels = 1,
            delayStep = 1,
            innerOperators = emptyList(),
            sideInputs = listOf(side)
        )
        val firstFrame = S5ApiFrameStageScratchExecutor.execute(
            workspace, plan, sideInputRowIndices = intArrayOf(1)
        )
        val secondFrame = S5ApiFrameStageScratchExecutor.execute(
            workspace, plan, sideInputRowIndices = intArrayOf(2)
        )
        assertArrayEquals(floatArrayOf(2f, 20f), firstFrame.copyPreActivationScratch(), 0f)
        assertArrayEquals(floatArrayOf(3f, 30f), secondFrame.copyPreActivationScratch(), 0f)
    }

    @Test
    fun rejectsMissingOrOutOfRangeFrameSideInputRowIndices() {
        val workspace = S5ApiFrameHistoryWorkspace(
            listOf(S5ApiFrameHistoryRingSpec(1, 1, 2))
        )
        val side = S5ApiFrameStageSideInput.fromCompactNumericRows(
            compactRows = floatArrayOf(1f, 2f),
            featureWidth = 2,
            rowCount = 1
        )
        val plan = S5ApiFrameStageScratchPlan(
            historyRingIndex = 0,
            channels = 1,
            delayStep = 1,
            innerOperators = emptyList(),
            sideInputs = listOf(side)
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageScratchExecutor.execute(workspace, plan)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageScratchExecutor.execute(
                workspace, plan, sideInputRowIndices = intArrayOf(1)
            )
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
