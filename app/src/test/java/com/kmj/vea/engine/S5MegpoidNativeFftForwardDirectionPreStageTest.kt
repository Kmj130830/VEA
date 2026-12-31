package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftForwardDirectionPreStageTest {
    @Test
    fun runsTheNativeForwardDirectionPreStageForThirtyTwoAndSixtyFourPoints() {
        for (fftSize in listOf(32, 64)) {
            val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(fftSize)
            val input = FloatArray(fftSize + 3) { index ->
                ((index * 17 + 3) % 29 - 14).toFloat() * 0.0625f
            }
            val first = input.copyOf()
            val second = input.copyOf()

            S5MegpoidNativeFftForwardDirectionPreStage.transformInPlace(
                fftSize = fftSize,
                work = first,
                coefficientTable = plan.floatCoefficients
            )
            S5MegpoidNativeFftForwardDirectionPreStage.transformInPlace(
                fftSize = fftSize,
                work = second,
                coefficientTable = plan.floatCoefficients
            )

            assertArrayEquals(first, second, 0f)
            assertTrue(first.copyOfRange(0, fftSize).all { it.isFinite() })
            assertArrayEquals(input.copyOfRange(fftSize, fftSize + 3),
                first.copyOfRange(fftSize, fftSize + 3), 0f)
            assertTrue(first.copyOfRange(0, fftSize).indices.any {
                first[it] != input[it]
            })
        }
    }

    @Test
    fun honorsTheSuppliedCoefficientBaseOffset() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(64)
        val prefix = FloatArray(9) { -100f - it }
        val extended = prefix + plan.floatCoefficients
        val input = FloatArray(64) { (it % 11 - 5).toFloat() * 0.125f }
        val actual = input.copyOf()
        val expected = input.copyOf()

        S5MegpoidNativeFftForwardDirectionPreStage.transformInPlace(
            fftSize = 64,
            work = actual,
            coefficientTable = extended,
            coefficientOffset = prefix.size
        )
        S5MegpoidNativeFftForwardDirectionPreStage.transformInPlace(
            fftSize = 64,
            work = expected,
            coefficientTable = plan.floatCoefficients
        )

        assertArrayEquals(expected, actual, 0f)
    }

    @Test
    fun rejectsMissingCoefficientHeaderOrWorkBeforeMutatingInput() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(64)
        val work = FloatArray(64) { (it + 1).toFloat() }
        val before = work.copyOf()

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftForwardDirectionPreStage.transformInPlace(
                fftSize = 64,
                work = work,
                coefficientTable = floatArrayOf(0f, 1f, 1f)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftForwardDirectionPreStage.transformInPlace(
                fftSize = 64,
                work = work.copyOf(63),
                coefficientTable = plan.floatCoefficients
            )
        }
        assertArrayEquals(before, work, 0f)
    }
}
