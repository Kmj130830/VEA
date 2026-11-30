package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFramePostStageActivationTest {
    @Test
    fun selectsNativeTanhForSelectorOne() {
        val activation = S5ApiFramePostStageActivation.fromNativeStateFlags(
            finalActivationSelector = 1,
            capLeakyReluAtFour = false
        )
        assertEquals(S5ApiFramePostStageActivation.NATIVE_TANH, activation)
        assertArrayEquals(
            floatArrayOf(
                S5ApiFrameMath.nativeTanh(-1f),
                S5ApiFrameMath.nativeTanh(0f),
                S5ApiFrameMath.nativeTanh(1f)
            ),
            activation.apply(floatArrayOf(-1f, 0f, 1f)),
            0f
        )
    }

    @Test
    fun selectsUncappedLeakyReluForEveryNonOneSelector() {
        val activation = S5ApiFramePostStageActivation.fromNativeStateFlags(
            finalActivationSelector = 0,
            capLeakyReluAtFour = false
        )
        assertArrayEquals(
            floatArrayOf(-0.02f, 0f, 2f, 8f),
            activation.apply(floatArrayOf(-2f, 0f, 2f, 8f)),
            0f
        )
    }

    @Test
    fun appliesOnlyAnUpperCapToLeakyRelu() {
        val activation = S5ApiFramePostStageActivation.fromNativeStateFlags(
            finalActivationSelector = 0,
            capLeakyReluAtFour = true
        )
        assertArrayEquals(
            floatArrayOf(-2f, -0.02f, 2f, 4f, 4f),
            activation.apply(floatArrayOf(-200f, -2f, 2f, 4f, 12f)),
            0f
        )
    }

    @Test
    fun tanhModeTakesPrecedenceOverTheClampFlag() {
        assertEquals(
            S5ApiFramePostStageActivation.NATIVE_TANH,
            S5ApiFramePostStageActivation.fromNativeStateFlags(1, true)
        )
    }

    @Test
    fun rejectsNonFiniteOutputInput() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFramePostStageActivation.LEAKY_RELU_001.apply(floatArrayOf(1f, Float.NaN))
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFramePostStageActivation.NATIVE_TANH.apply(floatArrayOf(Float.POSITIVE_INFINITY))
        }
    }
}
