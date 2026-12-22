package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidNativeFft256StageCallPlanTest {
    @Test
    fun recordsNative256StageOrderForParam2One() {
        val calls = S5MegpoidNativeFft256StageCallPlan.build(param2 = 1)

        assertEquals(
            listOf(
                S5MegpoidNativeFft256StageKernel.FUN_1800803F0,
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00,
                S5MegpoidNativeFft256StageKernel.FUN_18007DDC0,
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00,
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00,
                S5MegpoidNativeFft256StageKernel.FUN_180080940,
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00,
                S5MegpoidNativeFft256StageKernel.FUN_18007DDC0,
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00,
                S5MegpoidNativeFft256StageKernel.FUN_18007DDC0,
                S5MegpoidNativeFft256StageKernel.FUN_1800803F0,
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00,
                S5MegpoidNativeFft256StageKernel.FUN_18007DDC0,
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00,
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00,
                S5MegpoidNativeFft256StageKernel.FUN_1800803F0,
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00,
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00,
                S5MegpoidNativeFft256StageKernel.FUN_18007DDC0,
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00
            ),
            calls.map { it.kernel }
        )
        assertEquals(
            listOf(0, 0, 16, 32, 48, 64, 64, 80, 96, 112, 128, 128, 144, 160, 176, 192, 240, 192, 208, 224),
            calls.map { it.workOffsetFloats }
        )
        assertEquals(
            listOf(224, 248, 248, 248, 248, 192, 248, 248, 248, 248, 224, 248, 248, 248, 248, 224, 248, 248, 248, 248),
            calls.map { it.coefficientOffsetFromBaseFloats }
        )
        assertEquals(20, calls.size)
    }

    @Test
    fun param2ZeroSelectsInversePrepassAndDdc0InTheConditionalWindow() {
        val calls = S5MegpoidNativeFft256StageCallPlan.build(param2 = 0)
        val conditional = calls.subList(15, 17)

        assertEquals(
            listOf(
                S5MegpoidNativeFft256StageKernel.FUN_180080940,
                S5MegpoidNativeFft256StageKernel.FUN_18007DDC0
            ),
            conditional.map { it.kernel }
        )
        assertEquals(listOf(192, 240), conditional.map { it.workOffsetFloats })
        // The conditional tail advances param_5 by (param_4 - 0x80),
        // while the earlier inverse prepass uses (param_4 - 0x40).
        assertEquals(listOf(128, 224),
            conditional.map { it.coefficientOffsetFromBaseFloats })
        val earlierInverse = calls.first {
            it.kernel == S5MegpoidNativeFft256StageKernel.FUN_180080940 &&
                it.workOffsetFloats == 64
        }
        assertEquals(192, earlierInverse.coefficientOffsetFromBaseFloats)
    }

    @Test
    fun allCallsStayWithinThe256FloatSubstageWorkspace() {
        for (mode in listOf(0, 1, 2, -1)) {
            val calls = S5MegpoidNativeFft256StageCallPlan.build(
                param2 = mode,
                coefficientBaseSize = 256
            )
            assertEquals(20, calls.size)
            assertTrue(calls.all {
                it.workOffsetFloats + it.workspaceSpanFloats <= 256
            })
            assertTrue(calls.all {
                it.coefficientOffsetFromBaseFloats in 0 until 256
            })
        }
    }
}
