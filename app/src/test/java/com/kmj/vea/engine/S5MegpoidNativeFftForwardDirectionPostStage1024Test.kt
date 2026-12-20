package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftForwardDirectionPostStage1024Test {
    @Test
    fun buildsTheNativeTwoHundredFortyComplexPairSwapSchedule() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(1024)
        val swaps = S5MegpoidNativeFftForwardDirectionPostStage1024
            .buildSwapPlan(plan.integerSchedule)

        assertEquals(240, swaps.size)
        assertTrue(swaps.all {
            it.firstFloatOffset >= 0 &&
                it.secondFloatOffset >= 0 &&
                it.firstFloatOffset <= 1022 &&
                it.secondFloatOffset <= 1022 &&
                it.firstFloatOffset % 2 == 0 &&
                it.secondFloatOffset % 2 == 0
        })
    }

    @Test
    fun matchesAnIndependentTranslationOfTheNativeB930NestedLoopIndices() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(1024)
        val source = FloatArray(1024) { index -> (index * 17 + 3).toFloat() }
        val expected = source.copyOf()
        val actual = source.copyOf()

        applyNativeB930LoopReference(expected, plan.integerSchedule)
        S5MegpoidNativeFftForwardDirectionPostStage1024.apply(
            fftSize = 1024,
            work = actual,
            integerSchedule = plan.integerSchedule
        )

        assertArrayEquals(expected, actual, 0f)
    }

    /**
     * Direct index translation of the N=1024 non-uVar5==8 branch in
     * FUN_18007B930. This deliberately computes the pair addresses in the
     * loop rather than calling buildSwapPlan(), keeping the regression check
     * independent from the production swap-plan builder.
     */
    private fun applyNativeB930LoopReference(
        work: FloatArray,
        integerSchedule: IntArray
    ) {
        val rowOffsets = integerSchedule.copyOfRange(8, 16)

        fun swapComplexPair(first: Int, second: Int) {
            val real = work[first]
            val imaginary = work[first + 1]
            work[first] = work[second]
            work[first + 1] = work[second + 1]
            work[second] = real
            work[second + 1] = imaginary
        }

        for (outer in 0 until 8) {
            for (inner in 0 until outer) {
                val outerSchedule = rowOffsets[outer]
                val innerSchedule = rowOffsets[inner]
                val outerWalk = inner * 4
                val innerWalk = outer * 4
                val first = outerSchedule + outerWalk
                val second = innerSchedule + innerWalk

                // Native writes at the first two adjacent lanes.
                swapComplexPair(first, second)
                swapComplexPair(second + 32, first + 32)

                // Native upper-half pair crossings.
                swapComplexPair(second + 34, first + 544)
                swapComplexPair(first + 512, second + 2)
                swapComplexPair(first + 514, second + 514)
                swapComplexPair(second + 546, first + 546)
                swapComplexPair(second + 544, first + 34)
                swapComplexPair(first + 2, second + 512)
            }

            val rowBase = rowOffsets[outer] + outer * 4
            swapComplexPair(rowBase + 2, rowBase + 512)
            swapComplexPair(rowBase + 34, rowBase + 544)
        }
    }

    @Test
    fun appliesOnlyInPlaceComplexPairSwapsAndPreservesEveryFloatValue() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(1024)
        val work = FloatArray(1028) { (it + 1).toFloat() }
        val before = work.copyOf()

        S5MegpoidNativeFftForwardDirectionPostStage1024.apply(
            fftSize = 1024,
            work = work,
            integerSchedule = plan.integerSchedule
        )

        assertTrue(work.copyOfRange(0, 1024).indices.any { work[it] != before[it] })
        assertArrayEquals(before.sortedArray(), work.sortedArray(), 0f)
        assertArrayEquals(before.copyOfRange(1024, 1028),
            work.copyOfRange(1024, 1028), 0f)
    }

    @Test
    fun rejectsAnIncompleteNativeScheduleBeforeMutatingWorkspace() {
        val work = FloatArray(1024) { (it + 1).toFloat() }
        val before = work.copyOf()

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftForwardDirectionPostStage1024.apply(
                fftSize = 1024,
                work = work,
                integerSchedule = intArrayOf(256, 64, 0, 16)
            )
        }

        assertArrayEquals(before, work, 0f)
    }
}
