package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftThirtyTwoFloatStageExecutorTest {
    private fun coefficientTable(): FloatArray = FloatArray(160).also { table ->
        table[97] = 0.923879504f
        table[100] = 0.980785251f
        table[101] = 0.195090324f
        table[102] = 0.707106769f
        table[103] = -0.382683426f
        table[104] = 0.980785251f
        table[105] = 0.195090324f
    }

    @Test
    fun executesEvery512PointE820SegmentAtItsNativeWorkspaceOffset() {
        val original = FloatArray(512) { (it - 180).toFloat() * 0.03125f }
        val actual = original.copyOf()
        val expected = original.copyOf()
        val table = coefficientTable()
        val calls = S5MegpoidNativeFftThirtyTwoFloatStageExecutor.execute(
            work = actual,
            coefficientTable = table,
            fftSize = 512,
            param2 = 1
        )

        val expectedCalls = S5MegpoidNativeFftThirtyTwoFloatStagePlan.build(
            fftSize = 512,
            param2 = 1
        )
        for (call in expectedCalls) {
            val start = call.workOffsetFloats
            val segment = expected.copyOfRange(start, start + 32)
            S5MegpoidNativeFftThirtyTwoFloatStageKernel.transformInPlace(
                work = segment,
                coefficientTable = table,
                coefficientOffset = call.coefficientOffsetFloats
            )
            segment.copyInto(expected, destinationOffset = start)
        }

        assertEquals(expectedCalls, calls)
        assertArrayEquals(expected, actual, 0f)
    }

    @Test
    fun leavesWorkspaceOutsideNativeE820SegmentsUntouched() {
        val original = FloatArray(512) { it.toFloat() + 0.125f }
        val actual = original.copyOf()
        val calls = S5MegpoidNativeFftThirtyTwoFloatStageExecutor.execute(
            work = actual,
            coefficientTable = coefficientTable(),
            fftSize = 512,
            param2 = 1
        )
        val touched = BooleanArray(original.size)
        calls.forEach { call ->
            for (index in call.workOffsetFloats until call.workOffsetFloats + 32) {
                touched[index] = true
            }
        }

        for (index in original.indices) {
            if (!touched[index]) {
                assertEquals("index=$index", original[index], actual[index], 0f)
            }
        }
    }

    @Test
    fun validatesAllSegmentsBeforeMutatingAnyWorkspaceValue() {
        val work = FloatArray(320) { it.toFloat() }
        val before = work.copyOf()

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftThirtyTwoFloatStageExecutor.execute(
                work = work,
                coefficientTable = coefficientTable(),
                fftSize = 512,
                param2 = 1
            )
        }

        assertArrayEquals(before, work, 0f)
    }

    @Test
    fun validatesCoefficientRangesBeforeMutatingWorkspace() {
        val work = FloatArray(512) { it.toFloat() }
        val before = work.copyOf()

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftThirtyTwoFloatStageExecutor.execute(
                work = work,
                coefficientTable = FloatArray(100),
                fftSize = 512,
                param2 = 1
            )
        }

        assertArrayEquals(before, work, 0f)
    }
    @Test
    fun executesTheConditional512PointE820BlockAtOffset480WhenParam2IsZero() {
        val original = FloatArray(512) { (it + 1).toFloat() * 0.0234375f }
        val actual = original.copyOf()
        val table = coefficientTable()
        val calls = S5MegpoidNativeFftThirtyTwoFloatStageExecutor.execute(
            work = actual,
            coefficientTable = table,
            fftSize = 512,
            param2 = 0
        )

        assertEquals(listOf(32, 160, 224, 288, 480, 416), calls.map { it.workOffsetFloats })
        val expected = original.copyOfRange(480, 512)
        S5MegpoidNativeFftThirtyTwoFloatStageKernel.transformInPlace(
            work = expected,
            coefficientTable = table,
            coefficientOffset = 96
        )
        assertArrayEquals(expected, actual.copyOfRange(480, 512), 0f)
    }

    @Test
    fun executesThe128PointE820BlockAtOffset32() {
        val original = FloatArray(128) { (it - 50).toFloat() * 0.015625f }
        val actual = original.copyOf()
        val table = FloatArray(16).also {
            it[1] = 0.923879504f
            it[4] = 0.980785251f
            it[5] = 0.195090324f
            it[6] = 0.707106769f
            it[7] = -0.382683426f
            it[8] = 0.980785251f
            it[9] = 0.195090324f
        }

        val calls = S5MegpoidNativeFftThirtyTwoFloatStageExecutor.execute(
            work = actual,
            coefficientTable = table,
            fftSize = 128
        )

        assertEquals(listOf(32), calls.map { it.workOffsetFloats })
        val expected = original.copyOfRange(32, 64)
        S5MegpoidNativeFftThirtyTwoFloatStageKernel.transformInPlace(
            work = expected,
            coefficientTable = table,
            coefficientOffset = 0
        )
        assertArrayEquals(expected, actual.copyOfRange(32, 64), 0f)
    }

}
