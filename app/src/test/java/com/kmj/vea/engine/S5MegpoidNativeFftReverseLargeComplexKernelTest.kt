package com.kmj.vea.engine

import kotlin.math.cos
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftReverseLargeComplexKernelTest {
    @Test
    fun executesCb90ThenTheShared1024OuterPlanAndTheC1c0SelectorFourElseBranch() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(1024)
        val source = FloatArray(1028) { index ->
            (cos(index * 0.037) * 0.8 + (index % 17) * 0.002).toFloat()
        }
        val expected = source.copyOf()
        val actual = source.copyOf()

        S5MegpoidNativeFftReverseDirectionPreStage.transformInPlace(
            fftSize = 1024,
            work = expected,
            coefficientTable = plan.floatCoefficients
        )
        S5MegpoidNativeFft1024OuterStageExecutor.execute(
            work = expected,
            coefficientTable = plan.floatCoefficients
        )
        // C1C0's 1024 selector is 4, so its selector-4 schedule-driven
        // else branch runs after the shared outer stage.
        var selector = 1024 ushr 2
        while (selector > 8) selector = selector ushr 2
        assertEquals(4, selector)
        S5MegpoidNativeFftReverseDirectionPostStage1024.apply(
            fftSize = 1024,
            work = expected,
            integerSchedule = plan.integerSchedule
        )

        S5MegpoidNativeFftReverseLargeComplexKernel.transformInPlace(
            work = actual,
            fftSize = 1024,
            direction = S5MegpoidNativeFftDirection.NEGATIVE,
            integerSchedule = plan.integerSchedule,
            floatCoefficients = plan.floatCoefficients
        )

        assertArrayEquals(expected, actual, 0f)
        assertTrue(actual.copyOfRange(0, 1024).all { it.isFinite() })
        assertArrayEquals(source.copyOfRange(1024, 1028),
            actual.copyOfRange(1024, 1028), 0f)
    }

    @Test
    fun rejectsWrongDirectionAndIncompletePlanBeforeMutation() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(1024)
        val initial = FloatArray(1024) { (it + 1).toFloat() }
        val work = initial.copyOf()

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftReverseLargeComplexKernel.transformInPlace(
                work = work,
                fftSize = 1024,
                direction = S5MegpoidNativeFftDirection.POSITIVE,
                integerSchedule = plan.integerSchedule,
                floatCoefficients = plan.floatCoefficients
            )
        }
        assertArrayEquals(initial, work, 0f)

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftReverseLargeComplexKernel.transformInPlace(
                work = work,
                fftSize = 1024,
                direction = S5MegpoidNativeFftDirection.NEGATIVE,
                integerSchedule = plan.integerSchedule,
                floatCoefficients = plan.floatCoefficients.copyOf(251)
            )
        }
        assertArrayEquals(initial, work, 0f)
    }

    @Test
    fun commonSelectorDispatchesNegative1024ToTheReverseWrapper() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(1024)
        val initial = FloatArray(1028) { index -> (index % 31 - 15) * 0.015625f }
        val expected = initial.copyOf()
        val actual = initial.copyOf()

        S5MegpoidNativeFftReverseLargeComplexKernel.transformInPlace(
            work = expected,
            fftSize = 1024,
            direction = S5MegpoidNativeFftDirection.NEGATIVE,
            integerSchedule = plan.integerSchedule,
            floatCoefficients = plan.floatCoefficients
        )
        S5MegpoidNativeFftComplexDirectionKernelSelector.transformInPlace(
            work = actual,
            fftSize = 1024,
            direction = S5MegpoidNativeFftDirection.NEGATIVE,
            integerSchedule = plan.integerSchedule,
            floatCoefficients = plan.floatCoefficients
        )

        assertArrayEquals(expected, actual, 0f)
    }
}
