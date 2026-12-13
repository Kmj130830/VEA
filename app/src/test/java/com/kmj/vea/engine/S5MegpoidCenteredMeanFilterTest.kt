package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class S5MegpoidCenteredMeanFilterTest {
    @Test
    fun emptyInputReturnsAnEmptyVector() {
        assertEquals(
            0,
            S5MegpoidCenteredMeanFilter.apply(floatArrayOf()).size
        )
    }

    @Test
    fun inputsShorterThanFiveAreFilledWithTheWholeInputMean() {
        assertArrayEquals(
            floatArrayOf(5f),
            S5MegpoidCenteredMeanFilter.apply(floatArrayOf(5f)),
            0f
        )
        assertArrayEquals(
            floatArrayOf(2.5f, 2.5f, 2.5f, 2.5f),
            S5MegpoidCenteredMeanFilter.apply(floatArrayOf(1f, 2f, 3f, 4f)),
            0f
        )
    }

    @Test
    fun fiveSampleInputUsesTruncatedWindowsAtBothEdges() {
        val result = S5MegpoidCenteredMeanFilter.apply(
            floatArrayOf(1f, 2f, 3f, 4f, 5f)
        )

        assertArrayEquals(
            floatArrayOf(2f, 2.5f, 3f, 3.5f, 4f),
            result,
            0f
        )
    }

    @Test
    fun longerInputUsesCenteredFiveSampleRollingWindow() {
        val result = S5MegpoidCenteredMeanFilter.apply(
            floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f, 7f)
        )

        assertArrayEquals(
            floatArrayOf(2f, 2.5f, 3f, 4f, 5f, 5.5f, 6f),
            result,
            0f
        )
    }

    @Test
    fun constantInputRemainsConstantAtAllBoundaries() {
        assertArrayEquals(
            FloatArray(9) { -12.5f },
            S5MegpoidCenteredMeanFilter.apply(FloatArray(9) { -12.5f }),
            0f
        )
    }
}
