package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.math.cos
import kotlin.math.PI

class S5MegpoidNativeFftSixteenFloatButterflyTest {
    private val workInput = FloatArray(18) { (it + 1).toFloat() }
    private val coefficientTable = floatArrayOf(1f, cos(PI / 4.0).toFloat())

    @Test
    fun negativeDirectionMatchesNativeSixteenFloatOutputOrder() {
        val work = workInput.copyOf()

        S5MegpoidNativeFftSixteenFloatButterfly.transformInPlace(
            work,
            coefficientTable,
            S5MegpoidNativeFftDirection.NEGATIVE
        )

        assertArrayEquals(
            floatArrayOf(
                64f, 72f, -27.313708f, 11.313708f,
                -16f, 0f, -11.313708f, -4.6862917f,
                -8f, -8f, -4.6862917f, -11.313708f,
                0f, -16f, 11.313708f, -27.313708f,
                17f, 18f
            ),
            work,
            2e-5f
        )
    }

    @Test
    fun positiveDirectionMatchesNativeSixteenFloatOutputOrder() {
        val work = workInput.copyOf()

        S5MegpoidNativeFftSixteenFloatButterfly.transformInPlace(
            work,
            coefficientTable,
            S5MegpoidNativeFftDirection.POSITIVE
        )

        assertArrayEquals(
            floatArrayOf(
                64f, 72f, 11.313708f, -27.313708f,
                0f, -16f, -4.6862917f, -11.313708f,
                -8f, -8f, -11.313708f, -4.6862917f,
                -16f, 0f, -27.313708f, 11.313708f,
                17f, 18f
            ),
            work,
            2e-5f
        )
    }

    @Test
    fun preservesWorkTailAndUsesCoefficientEntryOne() {
        val work = FloatArray(20) { (it + 1).toFloat() }
        val tableA = floatArrayOf(999f, 0.5f)
        val tableB = floatArrayOf(-999f, 0.25f)
        val first = work.copyOf()
        val second = work.copyOf()

        S5MegpoidNativeFftSixteenFloatButterfly.transformInPlace(
            first, tableA, S5MegpoidNativeFftDirection.NEGATIVE
        )
        S5MegpoidNativeFftSixteenFloatButterfly.transformInPlace(
            second, tableB, S5MegpoidNativeFftDirection.NEGATIVE
        )

        assertArrayEquals(floatArrayOf(17f, 18f, 19f, 20f), first.copyOfRange(16, 20), 0f)
        assertArrayEquals(floatArrayOf(17f, 18f, 19f, 20f), second.copyOfRange(16, 20), 0f)
        org.junit.Assert.assertNotEquals(first[2], second[2])
    }

    @Test
    fun rejectsShortWorkAndCoefficientBuffers() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftSixteenFloatButterfly.transformInPlace(
                FloatArray(15), coefficientTable, S5MegpoidNativeFftDirection.NEGATIVE
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftSixteenFloatButterfly.transformInPlace(
                FloatArray(16), FloatArray(1), S5MegpoidNativeFftDirection.POSITIVE
            )
        }
    }
}
