package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftAlternateSixteenFloatButterflyTest {
    @Test
    fun matchesCapturedAlternateSixteenFloatPortFixture() {
        val work = FloatArray(20) { index -> (index + 1).toFloat() }
        val coefficients = floatArrayOf(
            99f,
            0.9238795f,
            0.3826834f,
            0.70710677f
        )
        val expected = floatArrayOf(
            -64.08505f,
            19.6150856f,
            -5.652195f,
            20.8625069f,
            30.311642f,
            2.87613f,
            3.4256105f,
            0.64627934f,
            -0.5526333f,
            4.226697f,
            0.37952614f,
            29.815037f,
            7.711377f,
            -3.9840164f,
            36.46173f,
            -58.057716f
        )

        S5MegpoidNativeFftAlternateSixteenFloatButterfly.transformInPlace(
            work = work,
            coefficientTable = coefficients
        )

        assertArrayEquals(expected, work.copyOfRange(0, 16), 1e-4f)
        assertArrayEquals(FloatArray(4) { (17 + it).toFloat() }, work.copyOfRange(16, 20), 0f)
    }

    @Test
    fun usesTheThreeCoefficientsAtTheSuppliedFloatOffset() {
        val prefix = floatArrayOf(-100f, -200f, -300f, -400f)
        val stage = floatArrayOf(1f, 2f, 3f, 4f)
        val suffix = floatArrayOf(0f, 0.9238795f, 0.3826834f, 0.70710677f)
        val coefficients = prefix + stage + suffix
        val input = FloatArray(16) { (it + 1).toFloat() }
        val expected = FloatArray(16) { input[it] }
        val actual = input.copyOf()

        S5MegpoidNativeFftAlternateSixteenFloatButterfly.transformInPlace(
            work = actual,
            coefficientTable = coefficients,
            coefficientOffset = prefix.size
        )
        S5MegpoidNativeFftAlternateSixteenFloatButterfly.transformInPlace(
            work = expected,
            coefficientTable = stage
        )

        assertArrayEquals(expected, actual, 0f)
    }

    @Test
    fun rejectsShortWorkAndIncompleteCoefficientBlocksBeforeMutation() {
        val work = FloatArray(16) { (it + 1).toFloat() }
        val snapshot = work.copyOf()

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftAlternateSixteenFloatButterfly.transformInPlace(
                work = work.copyOf(15),
                coefficientTable = floatArrayOf(0f, 1f, 1f, 1f)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftAlternateSixteenFloatButterfly.transformInPlace(
                work = work,
                coefficientTable = floatArrayOf(0f, 1f, 1f),
                coefficientOffset = 0
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftAlternateSixteenFloatButterfly.transformInPlace(
                work = work,
                coefficientTable = floatArrayOf(0f, 1f, 1f, 1f),
                coefficientOffset = -1
            )
        }

        assertArrayEquals(snapshot, work, 0f)
    }
}
