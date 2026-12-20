package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidNativeFft1024OuterStageCallPlanTest {
    @Test
    fun recordsNative1024OuterRecursivePassOrderAndWorkOffsets() {
        val calls = S5MegpoidNativeFft1024OuterStageCallPlan.build(1024)

        assertEquals(
            listOf(
                S5MegpoidNativeFft1024OuterKernel.FUN_1800803F0,
                S5MegpoidNativeFft1024OuterKernel.FUN_1800800C0,
                S5MegpoidNativeFft1024OuterKernel.FUN_1800803F0,
                S5MegpoidNativeFft1024OuterKernel.FUN_1800800C0,
                S5MegpoidNativeFft1024OuterKernel.FUN_180080940,
                S5MegpoidNativeFft1024OuterKernel.FUN_1800800C0,
                S5MegpoidNativeFft1024OuterKernel.FUN_1800803F0,
                S5MegpoidNativeFft1024OuterKernel.FUN_1800800C0
            ),
            calls.map { it.kernel }
        )
        assertEquals(
            listOf(768, 768, 512, 512, 256, 256, 0, 0),
            calls.map { it.workOffsetFloats }
        )
        assertEquals(
            listOf(128, null, 128, null, 0, null, 128, null),
            calls.map { it.coefficientOffsetFromBaseFloats }
        )
        assertEquals(List(8) { 256 }, calls.map { it.nativeLengthArgument })
        assertEquals(listOf(null, 1, null, 1, null, 0, null, 1),
            calls.map { it.secondModeArgument })
    }

    @Test
    fun everyOuterCallFitsThe1024FloatWorkspaceAndPreservesNativeModeBranch() {
        val calls = S5MegpoidNativeFft1024OuterStageCallPlan.build(1024)
        assertTrue(calls.all { it.workOffsetFloats + it.nativeLengthArgument!! <= 1024 })
        assertTrue(calls.filter {
            it.kernel == S5MegpoidNativeFft1024OuterKernel.FUN_1800800C0
        }.all { it.secondModeArgument == 0 || it.secondModeArgument == 1 })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnverifiedFftSizes() {
        S5MegpoidNativeFft1024OuterStageCallPlan.build(512)
    }
}
