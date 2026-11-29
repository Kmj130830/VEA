package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameRenderInputBuilderTest {
    private val history = floatArrayOf(
        1f, 2f, 3f,
        10f, 20f, 30f,
        100f, 200f, 300f
    )

    @Test
    fun concatenatesCallerPrefixAndDirectlySelectedHistoryRow() {
        val output = S5ApiFrameRenderInputBuilder.build(
            prefixFeatures = floatArrayOf(-1f, -2f),
            historyFrameMajor = history,
            historyFrameWidth = 3,
            frameIndex = 1,
            param8 = -1f,
            param9 = Float.NaN
        )
        assertArrayEquals(floatArrayOf(-1f, -2f, 10f, 20f, 30f), output, 0f)
    }

    @Test
    fun concatenatesPrefixAndInterpolatedHistoryRowWithNativeWeightClamping() {
        val output = S5ApiFrameRenderInputBuilder.build(
            prefixFeatures = floatArrayOf(7f),
            historyFrameMajor = history,
            historyFrameWidth = 3,
            frameIndex = 1,
            param8 = 2f,
            param9 = 0.25f
        )
        assertArrayEquals(floatArrayOf(7f, 32.5f, 65f, 97.5f), output, 0f)

        val clamped = S5ApiFrameRenderInputBuilder.build(
            prefixFeatures = floatArrayOf(7f),
            historyFrameMajor = history,
            historyFrameWidth = 3,
            frameIndex = 1,
            param8 = 2f,
            param9 = 5f
        )
        assertArrayEquals(floatArrayOf(7f, 100f, 200f, 300f), clamped, 0f)
    }

    @Test
    fun rejectsNonFinitePrefixAndInvalidHistoryControls() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameRenderInputBuilder.build(
                prefixFeatures = floatArrayOf(1f, Float.NaN),
                historyFrameMajor = history,
                historyFrameWidth = 3,
                frameIndex = 0,
                param8 = -1f,
                param9 = 0f
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameRenderInputBuilder.build(
                prefixFeatures = floatArrayOf(),
                historyFrameMajor = history,
                historyFrameWidth = 3,
                frameIndex = 3,
                param8 = -1f,
                param9 = 0f
            )
        }
    }
}
