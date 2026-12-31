package com.kmj.vea.engine

import kotlin.math.cos
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFft1024OuterStageExecutorTest {
    @Test
    fun executesTheFourNativeQuarterPassesAndTheirInner256Schedules() {
        val coefficients =
            S5MegpoidNativeFftPlanDescriptorBuilder.build(1024).floatCoefficients
        val initial = FloatArray(1028) { index ->
            (cos(index * 0.071) * 0.7 + index * 0.001).toFloat()
        }
        val expected = initial.copyOf()
        val actual = initial.copyOf()

        val expectedCalls = applyReferencePlan(expected, coefficients)
        val actualCalls = S5MegpoidNativeFft1024OuterStageExecutor.execute(
            work = actual,
            coefficientTable = coefficients
        )

        assertEquals(expectedCalls, actualCalls)
        assertEquals(8, actualCalls.size)
        assertEquals(
            listOf(1, 1, 0, 1),
            actualCalls.filter {
                it.kernel == S5MegpoidNativeFft1024OuterKernel.FUN_1800800C0
            }.map { it.secondModeArgument }
        )
        assertArrayEquals(expected, actual, 0f)
        assertTrue(actual.copyOfRange(0, 1024).all { it.isFinite() })
        assertArrayEquals(initial.copyOfRange(1024, 1028), actual.copyOfRange(1024, 1028), 0f)
    }

    @Test
    fun rejectsShortWorkspaceOrCoefficientPlanBeforeChangingAnySamples() {
        val coefficients =
            S5MegpoidNativeFftPlanDescriptorBuilder.build(1024).floatCoefficients

        val shortWorkspace = FloatArray(1023) { (it + 1).toFloat() }
        val shortWorkspaceBefore = shortWorkspace.copyOf()
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFft1024OuterStageExecutor.execute(
                work = shortWorkspace,
                coefficientTable = coefficients
            )
        }
        assertArrayEquals(shortWorkspaceBefore, shortWorkspace, 0f)

        val shortCoefficients = coefficients.copyOf(251)
        val fullWorkspace = FloatArray(1024) { (it + 1).toFloat() }
        val fullWorkspaceBefore = fullWorkspace.copyOf()
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFft1024OuterStageExecutor.execute(
                work = fullWorkspace,
                coefficientTable = shortCoefficients
            )
        }
        assertArrayEquals(fullWorkspaceBefore, fullWorkspace, 0f)
    }

    private fun applyReferencePlan(
        work: FloatArray,
        coefficientTable: FloatArray
    ): List<S5MegpoidNativeFft1024OuterStageCall> {
        val calls = S5MegpoidNativeFft1024OuterStageCallPlan.build(1024)
        for (call in calls) {
            val start = call.workOffsetFloats
            val span = call.nativeLengthArgument!!
            val segment = work.copyOfRange(start, start + span)
            when (call.kernel) {
                S5MegpoidNativeFft1024OuterKernel.FUN_1800803F0 ->
                    S5MegpoidNativeFftRadixEightPrepass.transformInPlace(
                        span, segment, coefficientTable,
                        call.coefficientOffsetFromBaseFloats!!
                    )
                S5MegpoidNativeFft1024OuterKernel.FUN_180080940 ->
                    S5MegpoidNativeFftRadixEightAlternatePrepass.transformInPlace(
                        span, segment, coefficientTable,
                        call.coefficientOffsetFromBaseFloats!!
                    )
                S5MegpoidNativeFft1024OuterKernel.FUN_1800800C0 ->
                    S5MegpoidNativeFft256StageExecutor.execute(
                        segment, coefficientTable, call.secondModeArgument!!, 256
                    )
            }
            segment.copyInto(work, destinationOffset = start)
        }
        return calls
    }
}
