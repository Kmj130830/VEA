package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftSmallComplexDirectionKernelTest {
    @Test
    fun dispatchesFourAndEightPointDirectionBranches() {
        for (fftSize in listOf(4, 8)) {
            for (direction in S5MegpoidNativeFftDirection.values()) {
                val input = FloatArray(fftSize + 2) { (it + 1).toFloat() }
                val expected = input.copyOf()
                val actual = input.copyOf()

                S5MegpoidNativeFftSmallButterfly.transformInPlace(
                    work = expected,
                    fftSize = fftSize,
                    direction = direction
                )
                S5MegpoidNativeFftSmallComplexDirectionKernel.transformInPlace(
                    work = actual,
                    fftSize = fftSize,
                    direction = direction,
                    integerSchedule = intArrayOf(fftSize / 4, 1),
                    floatCoefficients = FloatArray(fftSize / 2)
                )

                assertArrayEquals(expected, actual, 0f)
            }
        }
    }

    @Test
    fun dispatchesSixteenAndThirtyTwoPointDirectionBranches() {
        for (fftSize in listOf(16, 32)) {
            val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(fftSize)
            for (direction in S5MegpoidNativeFftDirection.values()) {
                val input = FloatArray(fftSize + 3) { index ->
                    ((index + 1) * 0.125f - 0.75f)
                }
                val expected = input.copyOf()
                val actual = input.copyOf()

                if (fftSize == 16) {
                    S5MegpoidNativeFftSixteenFloatButterfly.transformInPlace(
                        work = expected,
                        coefficientTable = plan.floatCoefficients,
                        direction = direction
                    )
                } else {
                    S5MegpoidNativeFftThirtyTwoFloatButterfly.transformInPlace(
                        work = expected,
                        coefficientTable = plan.floatCoefficients,
                        direction = direction
                    )
                }
                S5MegpoidNativeFftSmallComplexDirectionKernel.transformInPlace(
                    work = actual,
                    fftSize = fftSize,
                    direction = direction,
                    integerSchedule = plan.integerSchedule,
                    floatCoefficients = plan.floatCoefficients
                )

                assertArrayEquals(expected, actual, 0f)
            }
        }
    }

    @Test
    fun rejectsLargeStagedSizesBeforeMutatingTheWorkspace() {
        val work = FloatArray(64) { (it + 1).toFloat() }
        val original = work.copyOf()

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftSmallComplexDirectionKernel.transformInPlace(
                work = work,
                fftSize = 64,
                direction = S5MegpoidNativeFftDirection.POSITIVE,
                integerSchedule = intArrayOf(16, 16),
                floatCoefficients = FloatArray(32)
            )
        }

        assertArrayEquals(original, work, 0f)
    }
}
