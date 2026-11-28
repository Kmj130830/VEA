package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiBlockMatrixNativeDispatchTest {
    @Test
    fun plansOneFullTile() {
        val plan = S5ApiBlockMatrixNativeDispatch.plan(96)
        assertEquals(1, plan.size)
        assertEquals(S5ApiBlockMatrixDispatchTile(0, 96, false), plan.single())
    }

    @Test
    fun plansMultipleFullTiles() {
        val plan = S5ApiBlockMatrixNativeDispatch.plan(288)
        assertEquals(3, plan.size)
        assertEquals(listOf(0, 96, 192), plan.map { it.offset })
        assertTrue(plan.all { it.extent == 96 && !it.isTail })
    }

    @Test
    fun plansExactNativeTailWidths() {
        val tail32 = S5ApiBlockMatrixNativeDispatch.plan(128)
        assertEquals(listOf(96, 32), tail32.map { it.extent })
        assertFalse(tail32[0].isTail)
        assertTrue(tail32[1].isTail)

        val tail64 = S5ApiBlockMatrixNativeDispatch.plan(160)
        assertEquals(listOf(96, 64), tail64.map { it.extent })
        assertFalse(tail64[0].isTail)
        assertTrue(tail64[1].isTail)

        val tail96 = S5ApiBlockMatrixNativeDispatch.plan(192)
        assertEquals(listOf(96, 96), tail96.map { it.extent })
        assertTrue(tail96.all { !it.isTail })
    }

    @Test
    fun plansStandaloneTailExtents() {
        assertEquals(listOf(32), S5ApiBlockMatrixNativeDispatch.plan(32).map { it.extent })
        assertEquals(listOf(64), S5ApiBlockMatrixNativeDispatch.plan(64).map { it.extent })
    }

    @Test
    fun rejectsUnsupportedLogicalExtents() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixNativeDispatch.plan(0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixNativeDispatch.plan(31)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixNativeDispatch.plan(160 + 32 + 1)
        }
    }

    @Test
    fun offsetsCoverTheLogicalExtentWithoutGaps() {
        val logicalExtent = 96 * 4 + 64
        val plan = S5ApiBlockMatrixNativeDispatch.plan(logicalExtent)
        assertEquals(5, plan.size)
        assertEquals(logicalExtent, plan.sumOf { it.extent })
        plan.zipWithNext().forEach { (left, right) ->
            assertEquals(left.offset + left.extent, right.offset)
        }
    }
}
