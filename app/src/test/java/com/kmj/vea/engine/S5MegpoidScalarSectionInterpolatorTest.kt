package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidScalarSectionInterpolatorTest {
    @Test
    fun interpolatesFiniteSameSignEndpointsAndReturnsExactEndAtOne() {
        assertEquals(
            2f,
            S5MegpoidScalarSectionInterpolator.interpolate(1f, 3f, 0.5f),
            0f
        )
        assertEquals(
            -2f,
            S5MegpoidScalarSectionInterpolator.interpolate(-1f, -3f, 0.5f),
            0f
        )
        assertEquals(
            7f,
            S5MegpoidScalarSectionInterpolator.interpolate(2f, 7f, 1f),
            0f
        )
    }

    @Test
    fun finiteSameSignEndpointsUseNativeDirectionSensitiveBound() {
        // For [1,3], t<0 takes the lower side; t>1 extrapolates past end.
        assertEquals(
            -1f,
            S5MegpoidScalarSectionInterpolator.interpolate(1f, 3f, -1f),
            0f
        )
        assertEquals(
            5f,
            S5MegpoidScalarSectionInterpolator.interpolate(1f, 3f, 2f),
            0f
        )
        // Reversing endpoint order reverses the one-sided bound.
        assertEquals(
            5f,
            S5MegpoidScalarSectionInterpolator.interpolate(3f, 1f, -1f),
            0f
        )
        assertEquals(
            -1f,
            S5MegpoidScalarSectionInterpolator.interpolate(3f, 1f, 2f),
            0f
        )
    }

    @Test
    fun oppositeSignAndZeroEndpointsUseUnclampedLinearPath() {
        assertEquals(
            0f,
            S5MegpoidScalarSectionInterpolator.interpolate(-2f, 2f, 0.5f),
            0f
        )
        assertEquals(
            4f,
            S5MegpoidScalarSectionInterpolator.interpolate(0f, 2f, 2f),
            0f
        )
    }

    @Test
    fun nonFiniteFractionUsesNativeFallbackBranches() {
        assertEquals(
            Float.POSITIVE_INFINITY,
            S5MegpoidScalarSectionInterpolator.interpolate(
                1f, 3f, Float.POSITIVE_INFINITY
            ),
            0f
        )
        assertEquals(
            Float.NEGATIVE_INFINITY,
            S5MegpoidScalarSectionInterpolator.interpolate(
                3f, 1f, Float.POSITIVE_INFINITY
            ),
            0f
        )
        assertTrue(
            S5MegpoidScalarSectionInterpolator.interpolate(
                2f, 3f, Float.NaN
            ).isNaN()
        )
    }

    @Test
    fun nanEndpointUsesNativeSumFallback() {
        assertTrue(
            S5MegpoidScalarSectionInterpolator.interpolate(
                Float.NaN, 1f, 0.5f
            ).isNaN()
        )
    }
}
