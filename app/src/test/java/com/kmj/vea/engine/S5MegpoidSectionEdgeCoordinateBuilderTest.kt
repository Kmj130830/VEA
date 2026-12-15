package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class S5MegpoidSectionEdgeCoordinateBuilderTest {
    @Test
    fun firstHalfUsesFirstControlAndDecreasesTowardMidpoint() {
        assertEquals(
            0.5f,
            S5MegpoidSectionEdgeCoordinateBuilder.build(0, 4, 0.75f, 0.25f),
            0f
        )
        assertEquals(
            0.25f,
            S5MegpoidSectionEdgeCoordinateBuilder.build(2, 4, 0.75f, 0.25f),
            0f
        )
    }

    @Test
    fun midpointBelongsToFirstBranchAndEvaluatesToZero() {
        assertEquals(
            0f,
            S5MegpoidSectionEdgeCoordinateBuilder.build(4, 4, 0.75f, 0.25f),
            0f
        )
    }

    @Test
    fun secondHalfUsesSecondControlAndIncreasesFromMidpoint() {
        assertEquals(
            -0.125f,
            S5MegpoidSectionEdgeCoordinateBuilder.build(5, 4, 0.75f, 0.25f),
            0f
        )
        assertEquals(
            -0.5f,
            S5MegpoidSectionEdgeCoordinateBuilder.build(8, 4, 0.75f, 0.25f),
            0f
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonPositiveNativeHalfSegmentDivisor() {
        S5MegpoidSectionEdgeCoordinateBuilder.build(0, 0, 0.5f, 0.5f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeRelativeFrameIndex() {
        S5MegpoidSectionEdgeCoordinateBuilder.build(-1, 4, 0.5f, 0.5f)
    }
}
