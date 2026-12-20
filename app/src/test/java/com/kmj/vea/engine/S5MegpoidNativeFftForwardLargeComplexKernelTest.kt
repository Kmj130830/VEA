package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftForwardLargeComplexKernelTest {
    @Test
    fun composesForwardPreStage1024OuterCoreAndRequiredPostStage() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(1024)
        val work = FloatArray(1028) { index ->
            ((index * 13 + 7) % 41 - 20).toFloat() * 0.03125f
        }
        val initial = work.copyOf()
        var postStageCalled = false
        var postStageSnapshot = FloatArray(0)

        val kernel = S5MegpoidNativeFftForwardLargeComplexKernel(
            postStage = S5MegpoidNativeFftForwardPostStage {
                    fftSize, stageWork, integerSchedule ->
                assertEquals(1024, fftSize)
                assertEquals(plan.integerSchedule.toList(), integerSchedule.toList())
                postStageCalled = true
                postStageSnapshot = stageWork.copyOf()
                stageWork[0] += 0.25f
            }
        )

        kernel.transformInPlace(
            work = work,
            fftSize = 1024,
            direction = S5MegpoidNativeFftDirection.POSITIVE,
            integerSchedule = plan.integerSchedule,
            floatCoefficients = plan.floatCoefficients
        )

        assertTrue(postStageCalled)
        assertTrue(work.copyOfRange(0, 1024).all { it.isFinite() })
        assertTrue(work.copyOfRange(0, 1024).indices.any { work[it] != initial[it] })
        assertEquals(postStageSnapshot[0] + 0.25f, work[0], 0f)
        assertArrayEquals(initial.copyOfRange(1024, 1028),
            work.copyOfRange(1024, 1028), 0f)
    }

    @Test
    fun rejectsWrongDirectionOrIncompletePlanBeforeMutatingWork() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(1024)
        val initial = FloatArray(1024) { (it + 1).toFloat() }
        val work = initial.copyOf()
        var postCalled = false
        val kernel = S5MegpoidNativeFftForwardLargeComplexKernel(
            postStage = S5MegpoidNativeFftForwardPostStage { _, _, _ ->
                postCalled = true
            }
        )

        assertThrows(IllegalArgumentException::class.java) {
            kernel.transformInPlace(
                work = work,
                fftSize = 1024,
                direction = S5MegpoidNativeFftDirection.NEGATIVE,
                integerSchedule = plan.integerSchedule,
                floatCoefficients = plan.floatCoefficients
            )
        }
        assertArrayEquals(initial, work, 0f)
        assertFalse(postCalled)

        assertThrows(IllegalArgumentException::class.java) {
            kernel.transformInPlace(
                work = work,
                fftSize = 1024,
                direction = S5MegpoidNativeFftDirection.POSITIVE,
                integerSchedule = plan.integerSchedule,
                floatCoefficients = plan.floatCoefficients.copyOf(251)
            )
        }
        assertArrayEquals(initial, work, 0f)
        assertFalse(postCalled)
    }
}
