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
