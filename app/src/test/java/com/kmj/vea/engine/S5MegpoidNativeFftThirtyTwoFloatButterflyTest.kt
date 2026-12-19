package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftThirtyTwoFloatButterflyTest {
    private val coefficients = S5MegpoidNativeFftCoefficientTableBuilder.build(32)

    @Test
    fun negativeDirectionMatchesNativeThirtyTwoFloatOutputOrder() {
        val work = FloatArray(34) { (it + 1).toFloat() }

        S5MegpoidNativeFftThirtyTwoFloatButterfly.transformInPlace(
            work, coefficients, S5MegpoidNativeFftDirection.NEGATIVE
        )

        assertArrayEquals(
            floatArrayOf(
                256f, 272f, -96.43743f, 64.43743f,
                -54.62742f, 22.627417f, -39.945694f, 7.945692f,
                -32f, 0f, -26.690859f, -5.309141f,
                -22.627417f, -9.372583f, -19.182596f, -12.817406f,
                -16f, -16f, -12.817406f, -19.182596f,
                -9.372583f, -22.627417f, -5.309141f, -26.690859f,
                0f, -32f, 7.945692f, -39.945694f,
                22.627417f, -54.62742f, 64.43743f, -96.43743f,
                33f, 34f
            ),
            work,
            8e-5f
        )
    }

    @Test
    fun positiveDirectionMatchesNativeThirtyTwoFloatOutputOrder() {
        val work = FloatArray(34) { (it + 1).toFloat() }

        S5MegpoidNativeFftThirtyTwoFloatButterfly.transformInPlace(
            work, coefficients, S5MegpoidNativeFftDirection.POSITIVE
        )

        assertArrayEquals(
            floatArrayOf(
                256f, 272f, 64.43743f, -96.43743f,
                22.627417f, -54.62742f, 7.945692f, -39.945694f,
                0f, -32f, -5.309141f, -26.690859f,
                -9.372583f, -22.627417f, -12.817406f, -19.182596f,
                -16f, -16f, -19.182596f, -12.817406f,
                -22.627417f, -9.372583f, -26.690859f, -5.309141f,
                -32f, 0f, -39.945694f, 7.945692f,
                -54.62742f, 22.627417f, -96.43743f, 64.43743f,
                33f, 34f
            ),
            work,
            8e-5f
        )
    }

    @Test
    fun rejectsShortWorkAndCoefficientBuffers() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftThirtyTwoFloatButterfly.transformInPlace(
                FloatArray(31), coefficients, S5MegpoidNativeFftDirection.NEGATIVE
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftThirtyTwoFloatButterfly.transformInPlace(
                FloatArray(32), FloatArray(3), S5MegpoidNativeFftDirection.POSITIVE
            )
        }
    }
}
