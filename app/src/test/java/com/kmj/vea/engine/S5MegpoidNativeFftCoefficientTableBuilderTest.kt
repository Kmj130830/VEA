package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin

class S5MegpoidNativeFftCoefficientTableBuilderTest {
    @Test
    fun createsTheNativeEightPointCoefficientSuffix() {
        val table = S5MegpoidNativeFftCoefficientTableBuilder.build(8)
        val cosine = cos(atan(1.0f))

        assertEquals(4, table.size)
        assertEquals(0f, table[0], 0f)
        assertEquals(0f, table[1], 0f)
        assertEquals(cosine, table[2], 1e-7f)
        assertEquals(cosine * 0.5f, table[3], 1e-7f)
    }

    @Test
    fun buildsTheSixteenPointPrefixAndSuffixInNativeOrder() {
        val table = S5MegpoidNativeFftCoefficientTableBuilder.build(16)
        val step = atan(1.0f) / 2.0f

        assertEquals(8, table.size)
        assertEquals(1f, table[0], 0f)
        assertEquals(cos(atan(1.0f)), table[1], 1e-7f)
        assertEquals(cos(atan(1.0f)), table[4], 1e-7f)
        assertEquals(cos(step) * 0.5f, table[5], 1e-7f)
        assertEquals(cos(atan(1.0f)) * 0.5f, table[6], 1e-7f)
        assertEquals(sin(step) * 0.5f, table[7], 1e-7f)
    }

    @Test
    fun usesTheFourPointStageSpecialPathInsideThirtyTwoPointPlan() {
        val table = S5MegpoidNativeFftCoefficientTableBuilder.build(32)
        val step = atan(1.0f) / 4.0f

        assertEquals(16, table.size)
        assertEquals(cos(step + step), table[2], 1e-7f)
        assertEquals(sin(step + step), table[3], 1e-7f)
        assertEquals(1f, table[4], 0f)
        assertEquals(cos(atan(1.0f)), table[5], 1e-7f)
        assertEquals(0f, table[6], 0f)
        assertEquals(0f, table[7], 0f)
        assertEquals(cos(atan(1.0f)), table[8], 1e-7f)
        assertEquals(cos(step) * 0.5f, table[9], 1e-7f)
        assertEquals(sin(step) * 0.5f, table[15], 1e-7f)
    }

    @Test
    fun recursivelyCopiesExistingStageCoefficientsForLargerPlans() {
        val table = S5MegpoidNativeFftCoefficientTableBuilder.build(256)
        val fft64 = S5MegpoidNativeFftCoefficientTableBuilder.build(64)

        assertEquals(128, table.size)
        assertEquals(32, fft64.size)
        assertEquals(1f, table[32], 0f)
        assertEquals(cos(atan(1.0f)), table[33], 1e-7f)
        assertEquals(0.5f / table[4], table[34], 1e-7f)
        assertEquals(0.5f / table[6], table[35], 1e-7f)
        assertEquals(table[8], table[36], 0f)
        assertEquals(table[9], table[37], 0f)
        assertEquals(table[10], table[38], 0f)
        assertEquals(table[11], table[39], 0f)
        assertTrue(table.all { it.isFinite() })
    }

    @Test
    fun keepsPowerOfTwoCoefficientTablesInBoundsAndFinite() {
        for (fftSize in listOf(2, 4, 8, 16, 32, 64, 128, 256, 512, 1024, 2048, 4096, 8192)) {
            val table = S5MegpoidNativeFftCoefficientTableBuilder.build(fftSize)
            assertEquals(fftSize / 2, table.size)
            assertTrue("Non-finite coefficient for fftSize=$fftSize", table.all { it.isFinite() })
        }
    }

    @Test
    fun rejectsNonRadixTwoFftSizes() {
        for (fftSize in listOf(0, -8, 1, 3, 6, 12)) {
            org.junit.Assert.assertThrows(
                "Expected invalid FFT size to be rejected: $fftSize",
                IllegalArgumentException::class.java
            ) {
                S5MegpoidNativeFftCoefficientTableBuilder.build(fftSize)
            }
        }
    }
}
