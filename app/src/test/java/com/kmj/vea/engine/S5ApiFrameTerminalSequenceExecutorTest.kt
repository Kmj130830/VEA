package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameTerminalSequenceExecutorTest {
    private fun stageResult(value: Float, tail: Float = -7f) =
        S5ApiFrameStageScratchResult(
            preActivationScratch = floatArrayOf(value, tail),
            activatedScratch = floatArrayOf(value, tail),
            delayStep = 0,
            innerOperatorCount = 0,
            sideInputCount = 0
        )

    private fun terminal(
        weights: FloatArray,
        mode: S5ApiFrameStageTerminalDispatchMode
    ): S5ApiFrameStageTerminalOperator {
        val matrix = S5ApiBlockMatrix32(rowCount = 2, columnCount = 1)
        matrix.setValue(0, 0, weights[0])
        matrix.setValue(1, 0, weights[1])
        return S5ApiFrameBlockMatrix32TerminalOperator(matrix, mode)
    }

    @Test
    fun modeOneOverwritesTheOutputWithTheLastStageTerminalProjection() {
        val result = S5ApiFrameTerminalSequenceExecutor.execute(
            stageSequence = S5ApiFrameStageSequenceResult(
                listOf(stageResult(1f), stageResult(2f))
            ),
            terminalOperators = listOf(
                terminal(floatArrayOf(1f, 2f), S5ApiFrameStageTerminalDispatchMode.OVERWRITE),
                terminal(floatArrayOf(3f, 4f), S5ApiFrameStageTerminalDispatchMode.OVERWRITE)
            ),
            nativeMode = 1,
            initialOutputFrame = floatArrayOf(99f, 99f),
            finalActivation = S5ApiFramePostStageActivation.LEAKY_RELU_001
        )

        assertEquals(S5ApiFrameStageTerminalDispatchMode.OVERWRITE, result.dispatchMode)
        assertArrayEquals(floatArrayOf(6f, 8f), result.copyRawOutput(), 0f)
        assertArrayEquals(floatArrayOf(6f, 8f), result.copyActivatedOutput(), 0f)
    }

    @Test
    fun nonOneModeAccumulatesTerminalProjectionsOnTheCallerInitializedOutput() {
        val result = S5ApiFrameTerminalSequenceExecutor.execute(
            stageSequence = S5ApiFrameStageSequenceResult(
                listOf(stageResult(1f), stageResult(2f))
            ),
            terminalOperators = listOf(
                terminal(floatArrayOf(1f, 2f), S5ApiFrameStageTerminalDispatchMode.ACCUMULATE),
                terminal(floatArrayOf(3f, 4f), S5ApiFrameStageTerminalDispatchMode.ACCUMULATE)
            ),
            nativeMode = 0,
            initialOutputFrame = floatArrayOf(10f, 10f),
            finalActivation = S5ApiFramePostStageActivation.LEAKY_RELU_001
        )

        assertEquals(S5ApiFrameStageTerminalDispatchMode.ACCUMULATE, result.dispatchMode)
        assertArrayEquals(floatArrayOf(17f, 20f), result.copyRawOutput(), 0f)
        assertArrayEquals(floatArrayOf(17f, 20f), result.copyActivatedOutput(), 0f)
    }

    @Test
    fun appliesFinalNativeActivationAfterAllTerminalStages() {
        val result = S5ApiFrameTerminalSequenceExecutor.execute(
            stageSequence = S5ApiFrameStageSequenceResult(listOf(stageResult(1f))),
            terminalOperators = listOf(
                terminal(floatArrayOf(-5f, 6f), S5ApiFrameStageTerminalDispatchMode.ACCUMULATE)
            ),
            nativeMode = 2,
            initialOutputFrame = floatArrayOf(0f, 0f),
            finalActivation = S5ApiFramePostStageActivation.LEAKY_RELU_001_CAP_4
        )
        assertArrayEquals(floatArrayOf(-5f, 6f), result.copyRawOutput(), 0f)
        assertArrayEquals(floatArrayOf(-0.05f, 4f), result.copyActivatedOutput(), 0f)
    }

    @Test
    fun rejectsModeMismatchTerminalCountAndGeometryBeforeDispatch() {
        val sequence = S5ApiFrameStageSequenceResult(listOf(stageResult(1f)))
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameTerminalSequenceExecutor.execute(
                sequence,
                listOf(terminal(floatArrayOf(1f, 2f), S5ApiFrameStageTerminalDispatchMode.OVERWRITE)),
                nativeMode = 0,
                initialOutputFrame = floatArrayOf(0f, 0f),
                finalActivation = S5ApiFramePostStageActivation.LEAKY_RELU_001
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameTerminalSequenceExecutor.execute(
                sequence,
                emptyList(),
                nativeMode = 1,
                initialOutputFrame = floatArrayOf(0f, 0f),
                finalActivation = S5ApiFramePostStageActivation.LEAKY_RELU_001
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameTerminalSequenceExecutor.execute(
                sequence,
                listOf(terminal(floatArrayOf(1f, 2f), S5ApiFrameStageTerminalDispatchMode.OVERWRITE)),
                nativeMode = 1,
                initialOutputFrame = floatArrayOf(0f),
                finalActivation = S5ApiFramePostStageActivation.LEAKY_RELU_001
            )
        }
    }

    @Test
    fun blockMatrixTerminalOperatorUsesTheFirstChannelsOfTheTwoChannelScratch() {
        val op = terminal(floatArrayOf(2f, 3f), S5ApiFrameStageTerminalDispatchMode.OVERWRITE)
        val output = FloatArray(op.paddedOutputFeatures)
        op.applyToOutput(floatArrayOf(4f, 1000f), output)
        assertArrayEquals(floatArrayOf(8f, 12f), output.copyOf(2), 0f)
    }
}
