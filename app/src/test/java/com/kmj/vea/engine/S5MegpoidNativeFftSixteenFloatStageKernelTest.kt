package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftSixteenFloatStageKernelTest {
    @Test
    fun matchesTheDirectStageOrderFromNativeDb00() {
        val work = FloatArray(20) { (it + 1).toFloat() }
        val coefficients = floatArrayOf(99f, 0.9238795f)

        S5MegpoidNativeFftSixteenFloatStageKernel.transformInPlace(
            work = work,
            coefficientTable = coefficients
        )

        assertArrayEquals(
            floatArrayOf(
                64f, 72f, -8f, -8f, 0f, -16f, -16f, 0f,
                14.782072f, -30.782072f, -14.782072f, -1.2179279f,
                -1.2179279f, -14.782072f, -30.782072f, 14.782072f
            ),
            work.copyOfRange(0, 16),
            1e-4f
        )
        assertArrayEquals(
            floatArrayOf(17f, 18f, 19f, 20f),
            work.copyOfRange(16, 20),
            0f
        )
    }

    @Test
    fun readsTheTwiddleFromTheNativeCoefficientBlockOffset() {
        val input = FloatArray(16) { (it + 1).toFloat() }
        val prefix = floatArrayOf(-10f, -20f, -30f)
        val block = floatArrayOf(7f, 0.9238795f)
        val actual = input.copyOf()
        val expected = input.copyOf()

        S5MegpoidNativeFftSixteenFloatStageKernel.transformInPlace(
            work = actual,
            coefficientTable = prefix + block,
            coefficientOffset = prefix.size
        )
        S5MegpoidNativeFftSixteenFloatStageKernel.transformInPlace(
            work = expected,
            coefficientTable = block
        )

        assertArrayEquals(expected, actual, 0f)
    }

    @Test
    fun rejectsAnIncompleteTwiddleBlockBeforeMutatingWork() {
        val work = FloatArray(16) { (it + 1).toFloat() }
        val original = work.copyOf()

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftSixteenFloatStageKernel.transformInPlace(
                work = work,
                coefficientTable = floatArrayOf(0f)
            )
        }

        assertArrayEquals(original, work, 0f)
    }
}
