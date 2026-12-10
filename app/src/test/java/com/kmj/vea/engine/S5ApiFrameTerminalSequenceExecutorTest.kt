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
            finalActivationSelector = 1,
            initialOutputFrame = floatArrayOf(99f, 99f),
        )

        assertEquals(S5ApiFrameStageTerminalDispatchMode.OVERWRITE, result.dispatchMode)
        assertArrayEquals(floatArrayOf(6f, 8f), result.copyRawOutput(), 0f)
        assertArrayEquals(
            floatArrayOf(S5ApiFrameMath.nativeTanh(6f), S5ApiFrameMath.nativeTanh(8f)),
            result.copyActivatedOutput(),
            0f
        )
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
            finalActivationSelector = 0,
            initialOutputFrame = floatArrayOf(10f, 10f),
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
            finalActivationSelector = 0,
            initialOutputFrame = floatArrayOf(0f, 0f),
            capLeakyReluAtFour = true
        )
        assertArrayEquals(floatArrayOf(-5f, 6f), result.copyRawOutput(), 0f)
        assertArrayEquals(
            floatArrayOf(-5f * S5ApiFramePostStageActivation.LEAKY_SLOPE, 4f),
            result.copyActivatedOutput(),
            1e-7f
        )
    }

    @Test
    fun rejectsModeMismatchTerminalCountAndGeometryBeforeDispatch() {
        val sequence = S5ApiFrameStageSequenceResult(listOf(stageResult(1f)))
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameTerminalSequenceExecutor.execute(
                sequence,
                listOf(terminal(floatArrayOf(1f, 2f), S5ApiFrameStageTerminalDispatchMode.OVERWRITE)),
                nativeMode = 0,
                finalActivationSelector = 0,
                initialOutputFrame = floatArrayOf(0f, 0f),
                )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameTerminalSequenceExecutor.execute(
                sequence,
                emptyList(),
                nativeMode = 1,
                finalActivationSelector = 1,
                initialOutputFrame = floatArrayOf(0f, 0f),
                )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameTerminalSequenceExecutor.execute(
                sequence,
                listOf(terminal(floatArrayOf(1f, 2f), S5ApiFrameStageTerminalDispatchMode.OVERWRITE)),
                nativeMode = 1,
                finalActivationSelector = 1,
                initialOutputFrame = floatArrayOf(0f),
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

    @Test
    fun loadsTerminalMatrixFromTheStageTerminalModelNode() {
        val keys = S5ApiFrameModelPropertyKeys
        val json = """{
            "${keys.INITIAL_OPERATOR_BANK}":{},
            "${keys.PRE_STAGE_ENABLED}":false,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
            "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
            "${keys.STAGE_OBJECT_ARRAY}":[
                {
                    "${keys.STAGE_TERMINAL_OPERATOR}":{
                        "${S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY}":[3.0,4.0]
                    }
                }
            ]
        }"""
        val stage = S5ApiFrameModelTreeIndex.from(
            S5ApiFrameModelTreeTestFixture.parse(json)
        ).stages.single()

        val operator = S5ApiFrameStageTerminalOperatorLoader.load(
            stage = stage,
            channels = 1,
            finalOutputVectorWidth = 2,
            nativeMode = 1,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        val output = FloatArray(operator.paddedOutputFeatures)
        operator.applyToOutput(floatArrayOf(2f, 99f), output)

        assertEquals(1, operator.inputFeatures)
        assertEquals(2, operator.outputFeatures)
        assertEquals(S5ApiFrameStageTerminalDispatchMode.OVERWRITE, operator.dispatchMode)
        assertArrayEquals(floatArrayOf(6f, 8f), output.copyOf(2), 0f)
    }

    @Test
    fun loadsTypedHalfTerminalMatrixAndUsesAccumulatingMode() {
        val keys = S5ApiFrameModelPropertyKeys
        val json = """{
            "${keys.INITIAL_OPERATOR_BANK}":{},
            "${keys.PRE_STAGE_ENABLED}":false,
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":0,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":0,
            "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":2,
            "${keys.STAGE_OBJECT_ARRAY}":[
                {
                    "${keys.STAGE_TERMINAL_OPERATOR}":{
                        "${S5ApiFrameOperatorBankLoader.PAYLOAD_PROPERTY_KEY}":"*F16packed"
                    }
                }
            ]
        }"""
        val stage = S5ApiFrameModelTreeIndex.from(
            S5ApiFrameModelTreeTestFixture.parse(json)
        ).stages.single()
        val decoder = object : S5TypedTensorDecoder {
            override fun decodeFloatArray(encoded: String): FloatArray {
                require(encoded.startsWith("*F16"))
                return floatArrayOf(1f, 2f)
            }

            override fun decodeInt32Array(encoded: String): IntArray =
                throw UnsupportedOperationException("Terminal weights must be floating point.")
        }
        val operator = S5ApiFrameStageTerminalOperatorLoader.load(
            stage = stage,
            channels = 1,
            finalOutputVectorWidth = 2,
            nativeMode = 0,
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT16,
            tensorDecoder = decoder
        )
        val output = FloatArray(operator.paddedOutputFeatures)
        output[0] = 10f
        output[1] = 20f
        operator.applyToOutput(floatArrayOf(3f, 999f), output)

        assertEquals(S5ApiFrameStageTerminalDispatchMode.ACCUMULATE, operator.dispatchMode)
        assertArrayEquals(floatArrayOf(13f, 26f), output.copyOf(2), 0f)
    }


    @Test
    fun addsPreStageProjectionAfterTerminalSweepAndBeforeFinalActivation() {
        val result = S5ApiFrameTerminalSequenceExecutor.execute(
            stageSequence = S5ApiFrameStageSequenceResult(listOf(stageResult(2f))),
            terminalOperators = listOf(
                terminal(
                    floatArrayOf(3f, 4f),
                    S5ApiFrameStageTerminalDispatchMode.OVERWRITE
                )
            ),
            nativeMode = 1,
            finalActivationSelector = 0,
            initialOutputFrame = floatArrayOf(99f, 99f),
            preStageContribution = floatArrayOf(-1f, 2f)
        )

        // Terminal overwrite produces [6,8], then the optional pre-stage
        // vector is added, and only then the final leaky-ReLU is evaluated.
        assertArrayEquals(floatArrayOf(5f, 10f), result.copyRawOutput(), 0f)
        assertArrayEquals(floatArrayOf(5f, 10f), result.copyActivatedOutput(), 0f)
    }

    @Test
    fun finalActivationSelectorIsIndependentFromTerminalDispatchMode() {
        val result = S5ApiFrameTerminalSequenceExecutor.execute(
            stageSequence = S5ApiFrameStageSequenceResult(listOf(stageResult(1f))),
            terminalOperators = listOf(
                terminal(
                    floatArrayOf(3f, 5f),
                    S5ApiFrameStageTerminalDispatchMode.OVERWRITE
                )
            ),
            nativeMode = 1,
            finalActivationSelector = 0,
            initialOutputFrame = floatArrayOf(0f, 0f)
        )

        assertEquals(S5ApiFrameStageTerminalDispatchMode.OVERWRITE, result.dispatchMode)
        assertArrayEquals(floatArrayOf(3f, 5f), result.copyRawOutput(), 0f)
        assertArrayEquals(floatArrayOf(3f, 5f), result.copyActivatedOutput(), 0f)
    }

}
