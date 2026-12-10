package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameModelOperatorBankPreparerTest {
    private class SizedFloatDecoder : S5TypedTensorDecoder {
        override fun decodeFloatArray(encoded: String): FloatArray {
            require(encoded.startsWith("*F32:"))
            val count = encoded.substringAfter(':').toInt()
            return FloatArray(count) { 0.125f }
        }

        override fun decodeInt32Array(encoded: String): IntArray =
            throw UnsupportedOperationException("This fixture uses numeric delay values.")
    }

    private fun frameModelTree(
        initialWeightCount: Int = 26_752,
        innerWeightCount: Int = 24_576,
        terminalWeightCount: Int = 8_192,
        innerBiasCount: Int = 128,
        stageCount: Int = 9,
        innerOperatorCount: Int = 3,
        stageDelays: String = "[1,2,4,8,1,2,4,8,1]"
    ): S5ModelObjectTree {
        val k = S5ApiFrameModelPropertyKeys
        val g = S5ApiFrameModelNativeGeometry
        val projection = S5ApiFrameProjectionModelTreeIndex
        val weight = S5ApiFrameOperatorTensorIndex.WEIGHT_PROPERTY_KEY
        val bias = S5ApiFrameOperatorTensorIndex.BIAS_PROPERTY_KEY
        val stages = List(stageCount) {
            """
            {
              "${k.STAGE_INNER_OPERATOR_BANK}": {
                "$weight": "*F32:$innerWeightCount",
                "$bias": "*F32:$innerBiasCount"
              },
              "${k.STAGE_TERMINAL_OPERATOR}": {
                "$weight": "*F32:$terminalWeightCount"
              }
            }
            """.trimIndent()
        }.joinToString(",")
        val json = """
            {
              "${k.FRAME_CONFIGURATION}": {
                "${g.INITIAL_OPERATOR_COUNT_KEY}": 1,
                "${g.INITIAL_INPUT_FEATURE_WIDTHS_KEY}": 418,
                "${g.CHANNEL_COUNT_KEY}": 64,
                "${g.INNER_OPERATOR_COUNT_KEY}": $innerOperatorCount,
                "${g.STAGE_DELAY_STEPS_KEY}": $stageDelays,
                "${k.PRE_STAGE_OPERATOR_ENABLED}": false,
                "${k.AUXILIARY_HISTORY_MATRIX_COLUMN_COUNT}": 0,
                "${k.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}": 0,
                "${k.FINAL_OUTPUT_VECTOR_WIDTH}": 128,
                "${projection.BRANCH_COUNT_KEY}": 1,
                "${projection.HIDDEN_LAYER_COUNT_KEY}": 1,
                "${projection.HIDDEN_WIDTH_KEY}": [128],
                "${projection.BRANCH_OUTPUT_WIDTHS_KEY}": 40
              },
              "${k.INITIAL_OPERATOR_BANK}": {
                "$weight": "*F32:$initialWeightCount",
                "$bias": "*F32:64"
              },
              "${k.STAGE_OBJECT_ARRAY}": [$stages],
              "${projection.HIDDEN_PROJECTION_TABLE_KEY}": [[
                {"${projection.HIDDEN_LAYER_OPERATOR_KEY}": {
                  "$weight": "*F32:16384",
                  "$bias": "*F32:128"
                }}
              ]],
              "${projection.FINAL_PROJECTION_TABLE_KEY}": [{
                "$weight": "*F32:5120",
                "$bias": "*F32:40"
              }]
            }
        """.trimIndent()
        return S5ModelObjectTree.parseUtf8(json.toByteArray())
    }

    @Test
    fun preparesInitialInnerAndTerminalWeightsWithNativeGeometry() {
        val tree = frameModelTree()
        val index = S5ApiFrameModelTreeIndex.from(tree)
        val geometry = S5ApiFrameModelNativeGeometry.from(tree)

        val prepared = S5ApiFrameModelOperatorBankPreparer.prepare(
            modelTree = index,
            geometry = geometry,
            tensorDecoder = SizedFloatDecoder()
        )

        assertEquals(9, prepared.stageCount)
        assertEquals(64, prepared.initialOperatorBank.rowCount)
        assertEquals(418, prepared.initialOperatorBank.columnCount)
        assertEquals(1, prepared.initialOperatorBank.matrixCount)
        assertFalse(prepared.initialOperatorBank.isFloat16)

        assertEquals(9, prepared.stageInnerOperatorBanks.size)
        assertTrue(prepared.stageInnerOperatorBanks.all {
            it.rowCount == 128 && it.columnCount == 64 && it.matrixCount == 3 && !it.isFloat16
        })
        assertEquals(9, prepared.stageTerminalOperatorBanks.size)
        assertTrue(prepared.stageTerminalOperatorBanks.all {
            it.rowCount == 128 && it.columnCount == 64 && it.matrixCount == 1 && !it.isFloat16
        })

        assertEquals("weight", prepared.initialOperatorTensorMembers.weight.propertyName)
        assertEquals("bias", prepared.initialOperatorTensorMembers.bias!!.propertyName)
        assertTrue(prepared.stageInnerTensorMembers.all { it.bias != null })
        assertTrue(prepared.stageTerminalTensorMembers.all { it.bias == null })
        assertEquals(0.125f, prepared.initialOperatorBank.float32Matrix(0).valueAt(0, 0), 0f)
        assertEquals(0.125f, prepared.stageInnerOperatorBanks[0].float32Matrix(0).valueAt(0, 0), 0f)
        assertEquals(0.125f, prepared.stageTerminalOperatorBanks[0].float32Matrix(0).valueAt(0, 0), 0f)
    }

    @Test
    fun buildsInitialOperatorsAndOrderedStageRuntimePlansFromPreparedBanks() {
        val tree = frameModelTree()
        val prepared = S5ApiFrameModelOperatorBankPreparer.prepare(
            modelTree = S5ApiFrameModelTreeIndex.from(tree),
            geometry = S5ApiFrameModelNativeGeometry.from(tree),
            tensorDecoder = SizedFloatDecoder()
        )

        val initialOperators = prepared.createInitialOperators()
        assertEquals(1, initialOperators.size)
        assertEquals(418, initialOperators.single().inputFeatures)
        assertEquals(64, initialOperators.single().outputFeatures)

        val plans = prepared.createRuntimePlans(nativeTerminalMode = 0)
        assertEquals(9, plans.size)
        plans.forEachIndexed { index, plan ->
            assertEquals(index, plan.stageIndex)
            assertEquals(index + 1, plan.scratchPlan.historyRingIndex)
            assertEquals(64, plan.scratchPlan.channels)
            assertEquals(
                prepared.geometry.stageDelaySteps[index],
                plan.scratchPlan.delayStep
            )
            assertEquals(3, plan.scratchPlan.innerOperatorCount)
            assertEquals(0, plan.scratchPlan.sideInputCount)
            assertEquals(S5ApiFrameStageTerminalDispatchMode.ACCUMULATE,
                plan.terminalOperator.dispatchMode)
            assertEquals(64, plan.terminalOperator.inputFeatures)
            assertEquals(128, plan.terminalOperator.outputFeatures)
        }
    }

    @Test
    fun executesOneFrameThroughAllNinePreparedGenericFrameStages() {
        val tree = frameModelTree()
        val modelIndex = S5ApiFrameModelTreeIndex.from(tree)
        val geometry = S5ApiFrameModelNativeGeometry.from(tree)
        val banks = S5ApiFrameModelOperatorBankPreparer.prepare(
            modelTree = modelIndex,
            geometry = geometry,
            tensorDecoder = SizedFloatDecoder()
        )
        val layout = geometry.createHistoryWorkspaceLayout()
        val session = S5ApiFrameModelFrameSession.create(
            modelTree = modelIndex,
            layout = layout,
            stagePlans = banks.createRuntimePlans(nativeTerminalMode = 1),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
            preparedInitialOperators = banks.createInitialOperators()
        )

        val result = session.processFrame(
            inputFrame = FloatArray(418) { 1f },
            nativeMode = 1,
            finalActivationSelector = 1,
            initialTerminalOutput = FloatArray(128)
        )

        assertEquals(9, result.stageSequence.stageCount)
        assertEquals(128, result.terminalSequence.outputWidth)
        assertEquals(9, session.stageCount)
        assertEquals(418, session.initialInputFeatures)
        assertTrue(result.terminalSequence.copyActivatedOutput().all { it.isFinite() })
        assertArrayEquals(LongArray(10) { 1L }, session.workspace.copyCursors())
        assertNull(result.copyPostProjectionOutput())
    }

    @Test
    fun runsTheModelBacked128To40ProjectionAfterNineFrameStages() {
        val tree = frameModelTree()
        val modelIndex = S5ApiFrameModelTreeIndex.from(tree)
        val geometry = S5ApiFrameModelNativeGeometry.from(tree)
        val banks = S5ApiFrameModelOperatorBankPreparer.prepare(
            modelTree = modelIndex,
            geometry = geometry,
            tensorDecoder = SizedFloatDecoder()
        )
        val projectionStack = S5ApiFrameProjectionStackLoader.load(
            modelIndex = S5ApiFrameProjectionModelTreeIndex.from(tree),
            branchIndex = 0,
            hiddenActivation = S5ApiFrameHiddenActivation.TANH,
            clampLeakyReluToFour = false,
            finalTanhEnabled = true,
            tensorDecoder = SizedFloatDecoder()
        )
        val session = S5ApiFrameModelFrameSession.create(
            modelTree = modelIndex,
            layout = geometry.createHistoryWorkspaceLayout(),
            stagePlans = banks.createRuntimePlans(nativeTerminalMode = 1),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32,
            preparedInitialOperators = banks.createInitialOperators(),
            projectionStack = projectionStack
        )

        val result = session.processFrame(
            inputFrame = FloatArray(418) { 1f },
            nativeMode = 1,
            finalActivationSelector = 1,
            initialTerminalOutput = FloatArray(128)
        )

        assertEquals(128, result.terminalSequence.outputWidth)
        assertEquals(40, result.copyPostProjectionOutput()!!.size)
        assertTrue(result.copyPostProjectionOutput()!!.all { it.isFinite() })
    }

    @Test
    fun selectsOverwriteDispatchOnlyWhenNativeTerminalModeIsOne() {
        val tree = frameModelTree()
        val prepared = S5ApiFrameModelOperatorBankPreparer.prepare(
            modelTree = S5ApiFrameModelTreeIndex.from(tree),
            geometry = S5ApiFrameModelNativeGeometry.from(tree),
            tensorDecoder = SizedFloatDecoder()
        )

        val overwritePlans = prepared.createRuntimePlans(nativeTerminalMode = 1)
        assertTrue(overwritePlans.all {
            it.terminalOperator.dispatchMode == S5ApiFrameStageTerminalDispatchMode.OVERWRITE
        })
    }

    @Test
    fun rejectsOperatorPayloadLengthsThatDoNotMatchNativeConfiguration() {
        val tree = frameModelTree(innerWeightCount = 24_575)
        val index = S5ApiFrameModelTreeIndex.from(tree)
        val geometry = S5ApiFrameModelNativeGeometry.from(tree)

        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelOperatorBankPreparer.prepare(
                modelTree = index,
                geometry = geometry,
                tensorDecoder = SizedFloatDecoder()
            )
        }
    }

    @Test
    fun rejectsStageCountMismatchBeforeDecodingAnyWeights() {
        val tree = frameModelTree(
            stageCount = 8,
            stageDelays = "[1,2,4,8,1,2,4,8]"
        )
        val index = S5ApiFrameModelTreeIndex.from(tree)
        val geometry = S5ApiFrameModelNativeGeometry.from(tree).copy(
            stageDelaySteps = listOf(1, 2, 4, 8, 1, 2, 4, 8, 1)
        )

        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelOperatorBankPreparer.prepare(
                modelTree = index,
                geometry = geometry,
                tensorDecoder = SizedFloatDecoder()
            )
        }
    }

    @Test
    fun rejectsHeterogeneousInitialInputWidthsUntilNativeBankGeometryIsMapped() {
        val tree = frameModelTree()
        val geometry = S5ApiFrameModelNativeGeometry.from(tree).copy(
            initialOperatorCount = 2,
            initialInputFeatureWidths = listOf(418, 420)
        )

        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelOperatorBankPreparer.prepare(
                modelTree = S5ApiFrameModelTreeIndex.from(tree),
                geometry = geometry,
                tensorDecoder = SizedFloatDecoder()
            )
        }
    }
}
