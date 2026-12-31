package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftReverseDirectionPreStageTest {
    @Test
    fun runsNegativeDirectionPreStageForSmallAndMegpoidFftSizes() {
        for (fftSize in listOf(32, 64, 1024)) {
            val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(fftSize)
            val input = FloatArray(fftSize + 4) { index ->
                ((index * 19 + 5) % 53 - 26).toFloat() * 0.03125f
            }
            val first = input.copyOf()
            val second = input.copyOf()

            S5MegpoidNativeFftReverseDirectionPreStage.transformInPlace(
                fftSize = fftSize,
                work = first,
                coefficientTable = plan.floatCoefficients
            )
            S5MegpoidNativeFftReverseDirectionPreStage.transformInPlace(
                fftSize = fftSize,
                work = second,
                coefficientTable = plan.floatCoefficients
            )

            assertArrayEquals(first, second, 0f)
            assertTrue(first.copyOfRange(0, fftSize).all { it.isFinite() })
            assertArrayEquals(input.copyOfRange(fftSize, fftSize + 4),
                first.copyOfRange(fftSize, fftSize + 4), 0f)
            assertTrue(first.copyOfRange(0, fftSize).indices.any {
                first[it] != input[it]
            })
        }
    }

    @Test
    fun honorsCoefficientBaseOffsetWithoutChangingTheNativeLane() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(1024)
        val prefix = FloatArray(13) { -200f - it }
        val extendedTable = prefix + plan.floatCoefficients
        val input = FloatArray(1024) { (it % 23 - 11).toFloat() * 0.0625f }
        val actual = input.copyOf()
        val expected = input.copyOf()

        S5MegpoidNativeFftReverseDirectionPreStage.transformInPlace(
            fftSize = 1024,
            work = actual,
            coefficientTable = extendedTable,
            coefficientOffset = prefix.size
        )
        S5MegpoidNativeFftReverseDirectionPreStage.transformInPlace(
            fftSize = 1024,
            work = expected,
            coefficientTable = plan.floatCoefficients
        )

        assertArrayEquals(expected, actual, 0f)
    }

    @Test
    fun rejectsMissingCoefficientTailOrShortWorkspaceBeforeMutation() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(1024)
        val work = FloatArray(1024) { (it + 1).toFloat() }
        val before = work.copyOf()

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftReverseDirectionPreStage.transformInPlace(
                fftSize = 1024,
                work = work,
                coefficientTable = plan.floatCoefficients.copyOf(127)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftReverseDirectionPreStage.transformInPlace(
                fftSize = 1024,
                work = work.copyOf(1023),
                coefficientTable = plan.floatCoefficients
            )
        }

        assertArrayEquals(before, work, 0f)
    }
}
