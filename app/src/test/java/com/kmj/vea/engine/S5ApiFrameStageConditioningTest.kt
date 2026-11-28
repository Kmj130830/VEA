package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiFrameStageConditioningTest {
    private fun source(): S5ApiFrameStageSideInput =
        S5ApiFrameStageSideInput.fromCompactNumericRows(
            compactRows = floatArrayOf(
                1f, 10f,
                2f, 20f,
                3f, 30f,
                4f, 40f,
                5f, 50f,
                6f, 60f
            ),
            featureWidth = 2,
            rowCount = 6
        )

    @Test
    fun buildsPerRangeSideInputsAndComplementaryFloat32Matrix() {
        val conditioning = S5ApiFrameStageConditioning.fromNativeRanges(
            sourceRows = source(),
            ranges = listOf(
                S5ApiFrameSideInputRange(startRow = 1, rowCount = 2),
                S5ApiFrameSideInputRange(startRow = 4, rowCount = 1)
            ),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )

        assertEquals(2, conditioning.sideInputs.size)
        assertEquals(3, conditioning.intermediateColumnCount)
        assertArrayEquals(intArrayOf(0, 3, 5), conditioning.copyUncoveredFrameIndices())

        val matrix = conditioning.intermediateMatrix32!!
        assertEquals(2, matrix.layout.rowCount)
        assertEquals(3, matrix.layout.columnCount)
        assertArrayEquals(floatArrayOf(1f, 4f, 6f), FloatArray(3) { matrix.valueAt(0, it) }, 0f)
        assertArrayEquals(floatArrayOf(10f, 40f, 60f), FloatArray(3) { matrix.valueAt(1, it) }, 0f)

        val firstSideRow = FloatArray(2)
        val secondSideRow = FloatArray(2)
        conditioning.sideInputs[0].addTo(firstSideRow, 0)
        conditioning.sideInputs[0].addTo(secondSideRow, 1)
        assertArrayEquals(floatArrayOf(2f, 20f), firstSideRow, 0f)
        assertArrayEquals(floatArrayOf(3f, 30f), secondSideRow, 0f)

        val lastSideRow = FloatArray(2)
        conditioning.sideInputs[1].addTo(lastSideRow, 0)
        assertArrayEquals(floatArrayOf(5f, 50f), lastSideRow, 0f)
    }

    @Test
    fun buildsFloat16IntermediateUsingInjectedNativeSetterCallback() {
        val conditioning = S5ApiFrameStageConditioning.fromNativeRanges(
            sourceRows = source(),
            ranges = listOf(S5ApiFrameSideInputRange(startRow = 2, rowCount = 2)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT16,
            float16Encoder = S5ApiBlockMatrixFloat16Encoder { value -> value.toInt().toShort() }
        )

        assertNull(conditioning.intermediateMatrix32)
        val matrix = conditioning.intermediateMatrix16!!
        assertEquals(2, matrix.layout.rowCount)
        assertEquals(4, matrix.layout.columnCount)
        assertEquals(1, matrix.rawBitsAt(0, 0).toInt())
        assertEquals(2, matrix.rawBitsAt(0, 1).toInt())
        assertEquals(60, matrix.rawBitsAt(1, 3).toInt())
    }

    @Test
    fun returnsNoIntermediateMatrixWhenRangesCoverTheEntireTimeline() {
        val conditioning = S5ApiFrameStageConditioning.fromNativeRanges(
            sourceRows = source(),
            ranges = listOf(S5ApiFrameSideInputRange(0, 2), S5ApiFrameSideInputRange(2, 4)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )

        assertEquals(0, conditioning.intermediateColumnCount)
        assertTrue(conditioning.intermediateMatrix16 == null)
        assertTrue(conditioning.intermediateMatrix32 == null)
        assertNull(conditioning.createIntermediateOperator())
        assertEquals(2, conditioning.sideInputs.size)
    }

    @Test
    fun rejectsInvalidAndOverlappingRanges() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageConditioning.fromNativeRanges(
                source(), listOf(S5ApiFrameSideInputRange(5, 2)),
                S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageConditioning.fromNativeRanges(
                source(), listOf(S5ApiFrameSideInputRange(1, 0)),
                S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageConditioning.fromNativeRanges(
                source(),
                listOf(S5ApiFrameSideInputRange(1, 3), S5ApiFrameSideInputRange(3, 2)),
                S5ApiBlockMatrixStoragePrecision.FLOAT32
            )
        }
    }

    @Test
    fun requiresTheNativeFloat16ConversionCallback() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameStageConditioning.fromNativeRanges(
                source(),
                listOf(S5ApiFrameSideInputRange(1, 1)),
                S5ApiBlockMatrixStoragePrecision.FLOAT16
            )
        }
    }

    @Test
    fun buildsAFrameScratchPlanWithTheNativeIntermediateAndSideInputOperators() {
        val conditioning = S5ApiFrameStageConditioning.fromNativeRanges(
            sourceRows = source(),
            ranges = listOf(S5ApiFrameSideInputRange(startRow = 1, rowCount = 2)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        val plan = conditioning.createScratchPlan(
            historyRingIndex = 2,
            channels = 1,
            delayStep = 3,
            innerOperators = listOf(S5ApiFrameStageInnerOperator { _, _ -> }),
            intermediateInput = floatArrayOf(0.5f, 1.5f, 2.5f, 3.5f)
        )

        assertEquals(2, plan.historyRingIndex)
        assertEquals(1, plan.channels)
        assertEquals(3, plan.delayStep)
        assertEquals(1, plan.innerOperatorCount)
        assertEquals(1, plan.sideInputCount)
        assertTrue(plan.intermediateOperator != null)
        assertNull(plan.residualOrNull())
        assertArrayEquals(
            floatArrayOf(0.5f, 1.5f, 2.5f, 3.5f),
            plan.intermediateInputOrNull()!!,
            0f
        )
    }

    @Test
    fun validatesFrameLocalIntermediateInputAgainstTheMatrixColumnCount() {
        val conditioning = S5ApiFrameStageConditioning.fromNativeRanges(
            sourceRows = source(),
            ranges = listOf(S5ApiFrameSideInputRange(startRow = 1, rowCount = 2)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        assertThrows(IllegalArgumentException::class.java) {
            conditioning.createScratchPlan(
                historyRingIndex = 0,
                channels = 1,
                delayStep = 0,
                innerOperators = emptyList(),
                intermediateInput = floatArrayOf(1f, 2f)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            conditioning.createScratchPlan(
                historyRingIndex = 0,
                channels = 2,
                delayStep = 0,
                innerOperators = emptyList()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            conditioning.createScratchPlan(
                historyRingIndex = 0,
                channels = 1,
                delayStep = 0,
                innerOperators = emptyList()
            )
        }
    }


    @Test
    fun runsConditioningMatrixAndSideInputThroughTheExistingScratchExecutor() {
        val sourceRows = S5ApiFrameStageSideInput.fromCompactNumericRows(
            compactRows = floatArrayOf(1f, 10f, 2f, 20f, 3f, 30f),
            featureWidth = 2,
            rowCount = 3
        )
        val conditioning = S5ApiFrameStageConditioning.fromNativeRanges(
            sourceRows = sourceRows,
            ranges = listOf(S5ApiFrameSideInputRange(startRow = 1, rowCount = 1)),
            storagePrecision = S5ApiBlockMatrixStoragePrecision.FLOAT32
        )
        val workspace = S5ApiFrameHistoryWorkspace(
            listOf(S5ApiFrameHistoryRingSpec(elementCount = 1, slotStride = 1, historySlots = 2))
        )
        val plan = conditioning.createScratchPlan(
            historyRingIndex = 0,
            channels = 1,
            delayStep = 0,
            innerOperators = emptyList(),
            intermediateInput = floatArrayOf(4f, 5f)
        )

        val result = S5ApiFrameStageScratchExecutor.execute(
            workspace = workspace,
            plan = plan,
            sideInputRowIndices = intArrayOf(0)
        )

        // Complement rows are [1, 10] and [3, 30]:
        // [1, 3; 10, 30] * [4, 5] = [19, 190].
        // The selected side-input row [2, 20] is then accumulated.
        assertArrayEquals(floatArrayOf(21f, 210f), result.copyPreActivationScratch(), 0f)
        assertArrayEquals(
            floatArrayOf(S5ApiFrameMath.nativeStageActivation(21f), 210f),
            result.copyActivatedScratch(),
            0f
        )
    }

}
