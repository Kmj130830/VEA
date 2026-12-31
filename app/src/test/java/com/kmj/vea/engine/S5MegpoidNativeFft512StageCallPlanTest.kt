package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidNativeFft512StageCallPlanTest {
    @Test
    fun recordsEveryNative512StageCallInExactOrderForParam2One() {
        val calls = S5MegpoidNativeFft512StageCallPlan.build(param2 = 1)

        assertEquals(
            listOf(
                S5MegpoidNativeFft512StageKernel.FUN_1800803F0,
                S5MegpoidNativeFft512StageKernel.E140,
                S5MegpoidNativeFft512StageKernel.E820,
                S5MegpoidNativeFft512StageKernel.E140,
                S5MegpoidNativeFft512StageKernel.E140,
                S5MegpoidNativeFft512StageKernel.FUN_180080940,
                S5MegpoidNativeFft512StageKernel.E140,
                S5MegpoidNativeFft512StageKernel.E820,
                S5MegpoidNativeFft512StageKernel.E140,
                S5MegpoidNativeFft512StageKernel.E820,
                S5MegpoidNativeFft512StageKernel.FUN_1800803F0,
                S5MegpoidNativeFft512StageKernel.E140,
                S5MegpoidNativeFft512StageKernel.E820,
                S5MegpoidNativeFft512StageKernel.E140,
                S5MegpoidNativeFft512StageKernel.E140,
                S5MegpoidNativeFft512StageKernel.FUN_1800803F0,
                S5MegpoidNativeFft512StageKernel.E140,
                S5MegpoidNativeFft512StageKernel.E140,
                S5MegpoidNativeFft512StageKernel.E820,
                S5MegpoidNativeFft512StageKernel.E140
            ),
            calls.map { it.kernel }
        )
        assertEquals(
            listOf(0, 0, 32, 64, 96, 128, 128, 160, 192, 224, 256, 256, 288, 320, 352, 384, 480, 384, 416, 448),
            calls.map { it.workOffsetFloats }
        )
        assertEquals(
            listOf(64, 120, 96, 120, 120, 0, 120, 96, 120, 96, 64, 120, 96, 120, 120, 64, 120, 120, 96, 120),
            calls.map { it.coefficientOffsetFloats }
        )
        assertEquals(listOf(0x80, 0x80, 0x80, 0x80), calls.mapNotNull { it.nativeLengthArgument })
        assertEquals(20, calls.size)
    }

    @Test
    fun recordsConditionalInversePrepassAndE820ForParam2Zero() {
        val calls = S5MegpoidNativeFft512StageCallPlan.build(param2 = 0)
        val conditional = calls.subList(15, 17)

        assertEquals(
            listOf(
                S5MegpoidNativeFft512StageKernel.FUN_180080940,
                S5MegpoidNativeFft512StageKernel.E820
            ),
            conditional.map { it.kernel }
        )
        assertEquals(listOf(384, 480), conditional.map { it.workOffsetFloats })
        assertEquals(listOf(0, 96), conditional.map { it.coefficientOffsetFloats })
        assertEquals(20, calls.size)
    }

    @Test
    fun allOffsetsAreFloatAlignedAndStayInside512PointWorkspace() {
        for (mode in listOf(0, 1, -1)) {
            val calls = S5MegpoidNativeFft512StageCallPlan.build(mode)
            assertTrue(calls.all { it.workOffsetFloats >= 0 })
            assertTrue(calls.all { it.workOffsetFloats + it.workspaceSpanFloats <= 512 })
            assertTrue(calls.all { it.coefficientOffsetFloats >= 0 })
            assertTrue(calls.all { it.coefficientOffsetFloats <= 120 })
        }
    }
}
