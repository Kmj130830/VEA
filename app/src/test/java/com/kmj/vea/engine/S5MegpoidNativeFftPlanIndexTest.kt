package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftPlanIndexTest {
    @Test
    fun mapsPowerOfTwoFftSizesToTheirBitPositions() {
        val cases = mapOf(
            1 to 0,
            2 to 1,
            4 to 2,
            8 to 3,
            16 to 4,
            256 to 8,
            512 to 9,
            1024 to 10,
            2048 to 11
        )

        for ((fftSize, expectedIndex) in cases) {
            assertEquals(
                "Unexpected plan index for fftSize=$fftSize",
                expectedIndex,
                S5MegpoidNativeFftPlanIndex.fromFftSize(fftSize)
            )
        }
    }

    @Test
    fun matchesHighestSetBitForNonPowerOfTwoSizes() {
        val cases = mapOf(
            3 to 1,
            5 to 2,
            7 to 2,
            255 to 7,
            257 to 8,
            768 to 9,
            1536 to 10,
            Int.MAX_VALUE to 30
        )

        for ((fftSize, expectedIndex) in cases) {
            assertEquals(
                "Unexpected floor-log2 plan index for fftSize=$fftSize",
                expectedIndex,
                S5MegpoidNativeFftPlanIndex.fromFftSize(fftSize)
            )
        }
    }

    @Test
    fun rejectsZeroAndNegativeFftSizes() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftPlanIndex.fromFftSize(0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftPlanIndex.fromFftSize(-1)
        }
    }
}
