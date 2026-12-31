package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidNativeFftThirtyTwoFloatStageKernelTest {
    private val coefficientOffset = 2
    private val coefficients = FloatArray(20).also { table ->
        val values = floatArrayOf(
            0.923879504f,
            0.980785251f,
            0.195090324f,
            0.707106769f,
            -0.382683426f,
            0.980785251f,
            0.195090324f
        )
        val indexes = intArrayOf(3, 6, 7, 8, 9, 10, 11)
        for (index in values.indices) table[indexes[index]] = values[index]
    }

    @Test
    fun matchesTheDecompiledNativeKernelVectorAndPreservesWorkTail() {
        val work = FloatArray(34) { 0.25f + it.toFloat() * 0.17f }

        S5MegpoidNativeFftThirtyTwoFloatStageKernel.transformInPlace(
            work = work,
            coefficientTable = coefficients,
            coefficientOffset = coefficientOffset
        )

        assertArrayEquals(
            floatArrayOf(
                -45.0707588f, 14.5546846f, -0.641925812f, 3.61064816f,
                -2.04720545f, 6.79014111f, 2.94022417f, 0.504093885f,
                -8.3696394f, 9.72665501f, 8.27534199f, -0.638181686f,
                6.56006479f, 3.51020002f, 15.2338943f, -10.9382401f,
                -10.08389f, 15.2718563f, 1.49333858f, 6.03959131f,
                1.95325518f, 1.41791534f, 7.04125166f, -0.926177979f,
                0.894393682f, 2.26956415f, 6.22848511f, -0.867903233f,
                0.381217957f, 6.89416122f, 19.2119484f, -50.4990082f,
                5.69f, 5.86f
            ),
            work,
            2e-5f
        )
    }

    @Test
    fun zeroInputRemainsZeroAndDoesNotChangeTheTail() {
        val work = FloatArray(35)
        work[32] = 12.5f
        work[33] = -7.25f
        work[34] = 3f

        S5MegpoidNativeFftThirtyTwoFloatStageKernel.transformInPlace(
            work = work,
            coefficientTable = coefficients,
            coefficientOffset = coefficientOffset
        )

        assertTrue(work.copyOfRange(0, 32).all { it == 0f })
        assertArrayEquals(floatArrayOf(12.5f, -7.25f, 3f), work.copyOfRange(32, 35), 0f)
    }

    @Test
    fun rejectsShortWorkAndInvalidCoefficientBlocks() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftThirtyTwoFloatStageKernel.transformInPlace(
                FloatArray(31), coefficients, coefficientOffset
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftThirtyTwoFloatStageKernel.transformInPlace(
                FloatArray(32), FloatArray(9), 0
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftThirtyTwoFloatStageKernel.transformInPlace(
                FloatArray(32), coefficients, -1
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftThirtyTwoFloatStageKernel.transformInPlace(
                FloatArray(32), coefficients, coefficients.size - 9
            )
        }
    }
    @Test
    fun resolvesNativeCoefficientOffsetFromPlanQuarterSize() {
        assertEquals(0, S5MegpoidNativeFftThirtyTwoFloatStageKernel.coefficientOffsetForQuarterSize(32))
        assertEquals(32, S5MegpoidNativeFftThirtyTwoFloatStageKernel.coefficientOffsetForQuarterSize(64))
        assertEquals(96, S5MegpoidNativeFftThirtyTwoFloatStageKernel.coefficientOffsetForQuarterSize(128))
    }

    @Test
    fun rejectsQuarterSizesThatCannotReachTheNativeThirtyTwoFloatStage() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftThirtyTwoFloatStageKernel.coefficientOffsetForQuarterSize(16)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftThirtyTwoFloatStageKernel.coefficientOffsetForQuarterSize(48)
        }
    }

}
