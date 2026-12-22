package com.kmj.vea.engine

import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFft256StageExecutorTest {
    @Test
    fun executesEveryNativeInnerStageInPlanOrderForBothParam2Branches() {
        val coefficients =
            S5MegpoidNativeFftPlanDescriptorBuilder.build(1024).floatCoefficients

        for (param2 in listOf(0, 1)) {
            val initial = FloatArray(260) { index ->
                (sin(index * 0.17) + index * 0.031).toFloat()
            }
            val expected = initial.copyOf()
            val actual = initial.copyOf()

            val expectedCalls = applyReferencePlan(
                work = expected,
                coefficientTable = coefficients,
                param2 = param2
            )
            val actualCalls = S5MegpoidNativeFft256StageExecutor.execute(
                work = actual,
                coefficientTable = coefficients,
                param2 = param2
            )

            assertEquals(expectedCalls, actualCalls)
            assertEquals(20, actualCalls.size)
            assertArrayEquals(expected, actual, 0f)
            assertTrue(actual.copyOfRange(0, 256).all { it.isFinite() })
            assertArrayEquals(initial.copyOfRange(256, 260), actual.copyOfRange(256, 260), 0f)
        }
    }

    @Test
    fun preflightsTheWholeWorkspaceAndCoefficientPlanBeforeWritingAnyStage() {
        val coefficients =
            S5MegpoidNativeFftPlanDescriptorBuilder.build(1024).floatCoefficients

        val shortWorkspace = FloatArray(255) { (it + 1).toFloat() }
        val workspaceBefore = shortWorkspace.copyOf()
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFft256StageExecutor.execute(
                work = shortWorkspace,
                coefficientTable = coefficients,
                param2 = 1
            )
        }
        assertArrayEquals(workspaceBefore, shortWorkspace, 0f)

        val shortCoefficients = coefficients.copyOf(251)
        val fullWorkspace = FloatArray(256) { (it + 1).toFloat() }
        val fullBefore = fullWorkspace.copyOf()
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFft256StageExecutor.execute(
                work = fullWorkspace,
                coefficientTable = shortCoefficients,
                param2 = 1
            )
        }
        assertArrayEquals(fullBefore, fullWorkspace, 0f)
    }

    private fun applyReferencePlan(
        work: FloatArray,
        coefficientTable: FloatArray,
        param2: Int
    ): List<S5MegpoidNativeFft256StageCall> {
        val calls = S5MegpoidNativeFft256StageCallPlan.build(param2)
        for (call in calls) {
            val start = call.workOffsetFloats
            val segment = work.copyOfRange(start, start + call.workspaceSpanFloats)
            when (call.kernel) {
                S5MegpoidNativeFft256StageKernel.FUN_1800803F0 ->
                    S5MegpoidNativeFftRadixEightPrepass.transformInPlace(
                        call.nativeLengthArgument!!,
                        segment,
                        coefficientTable,
                        call.coefficientOffsetFromBaseFloats
                    )
                S5MegpoidNativeFft256StageKernel.FUN_180080940 ->
                    S5MegpoidNativeFftRadixEightAlternatePrepass.transformInPlace(
                        call.nativeLengthArgument!!,
                        segment,
                        coefficientTable,
                        call.coefficientOffsetFromBaseFloats
                    )
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00 ->
                    S5MegpoidNativeFftSixteenFloatStageKernel.transformInPlace(
                        segment,
                        coefficientTable,
                        call.coefficientOffsetFromBaseFloats
                    )
                S5MegpoidNativeFft256StageKernel.FUN_18007DDC0 ->
                    S5MegpoidNativeFftAlternateSixteenFloatButterfly.transformInPlace(
                        segment,
                        coefficientTable,
                        call.coefficientOffsetFromBaseFloats
                    )
            }
            segment.copyInto(work, destinationOffset = start)
        }
        return calls
    }
}
