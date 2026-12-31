package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftThirtyTwoFloatStagePlanTest {
    @Test
    fun routesThe128PointCallerToItsSingleE820Block() {
        val calls = S5MegpoidNativeFftThirtyTwoFloatStagePlan.build(128)

        assertEquals(
            listOf(S5MegpoidNativeFftThirtyTwoFloatStageCall(
                workOffsetFloats = 32,
                coefficientOffsetFloats = 0
            )),
            calls
        )
    }

    @Test
    fun routesEvery512PointE820CallInNativeCallOrderWhenParam2IsZero() {
        val calls = S5MegpoidNativeFftThirtyTwoFloatStagePlan.build(
            fftSize = 512,
            param2 = 0
        )

        assertEquals(
            listOf(32, 160, 224, 288, 480, 416),
            calls.map { it.workOffsetFloats }
        )
        assertEquals(
            listOf(96, 96, 96, 96, 96, 96),
            calls.map { it.coefficientOffsetFloats }
        )
    }

    @Test
    fun omitsConditional512PointE820CallWhenParam2IsNonZero() {
        val calls = S5MegpoidNativeFftThirtyTwoFloatStagePlan.build(
            fftSize = 512,
            param2 = 1
        )

        assertEquals(
            listOf(32, 160, 224, 288, 416),
            calls.map { it.workOffsetFloats }
        )
        assertEquals(5, calls.size)
    }

    @Test
    fun rejectsUnverifiedFftSizes() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftThirtyTwoFloatStagePlan.build(256)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftThirtyTwoFloatStagePlan.build(1024)
        }
    }
    @Test
    fun requiresExplicitSecondArgumentFor512PointCaller() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftThirtyTwoFloatStagePlan.build(512)
        }
    }

}
