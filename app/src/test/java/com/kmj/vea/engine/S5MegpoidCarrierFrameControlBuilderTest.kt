package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidCarrierFrameControlBuilderTest {
    @Test
    fun usesRecoveredNativeEpsilonWhenNotOverridden() {
        val controls = S5MegpoidCarrierFrameControlBuilder.build(
            featureMatrix = floatArrayOf(2f, 2f, 2f, 2f),
            descriptorCountAt20 = 2,
            descriptorCountAt60 = 2,
            statistics = ReferenceS5MegpoidStatisticsKernel
        )

        assertEquals(1.0e-6f, S5MegpoidCarrierFrameControlBuilder.NATIVE_EPSILON_AT_ROOT_15C, 0f)
        // Float32 sqrt(1e-6f) rounds below 0.001, so 1/sqrt(epsilon)
        // is 999.99994f and the native int32 conversion truncates to 999.
        assertEquals(999, controls.inverseStdWordInt32)
    }

    @Test
    fun derivesNativeInt32MeanAndInverseStdControls() {
        val controls = S5MegpoidCarrierFrameControlBuilder.build(
            featureMatrix = floatArrayOf(2f, 2f, 2f, 2f),
            descriptorCountAt20 = 2,
            descriptorCountAt60 = 2,
            epsilonAtRoot15C = 0.25f,
            statistics = ReferenceS5MegpoidStatisticsKernel
        )

        assertEquals(2, controls.meanWordInt32)
        assertEquals(2, controls.inverseStdWordInt32)
        assertEquals(4, controls.elementCount)
        assertEquals(2f, controls.amplitude, 0f)
        assertEquals(2f, controls.scale, 0f)
    }

    @Test
    fun truncatesNegativeMeanTowardZeroLikeFloatToInt32() {
        val controls = S5MegpoidCarrierFrameControlBuilder.build(
            featureMatrix = floatArrayOf(-2.8f, -2.2f),
            descriptorCountAt20 = 1,
            descriptorCountAt60 = 2,
            epsilonAtRoot15C = 0.16f,
            statistics = ReferenceS5MegpoidStatisticsKernel
        )

        assertEquals(-2, controls.meanWordInt32)
        assertEquals(-2f, controls.amplitude, 0f)
    }

    @Test
    fun rejectsWrongDescriptorGeometry() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidCarrierFrameControlBuilder.build(
                featureMatrix = floatArrayOf(1f, 2f, 3f),
                descriptorCountAt20 = 2,
                descriptorCountAt60 = 2,
                epsilonAtRoot15C = 0.1f,
                statistics = ReferenceS5MegpoidStatisticsKernel
            )
        }
    }

    @Test
    fun rejectsNonFiniteFeaturesAndDegenerateZeroEpsilon() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidCarrierFrameControlBuilder.build(
                featureMatrix = floatArrayOf(1f, Float.NaN),
                descriptorCountAt20 = 1,
                descriptorCountAt60 = 2,
                epsilonAtRoot15C = 0.1f,
                statistics = ReferenceS5MegpoidStatisticsKernel
            )
        }

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidCarrierFrameControlBuilder.build(
                featureMatrix = floatArrayOf(1f, 1f),
                descriptorCountAt20 = 1,
                descriptorCountAt60 = 2,
                epsilonAtRoot15C = 0f,
                statistics = ReferenceS5MegpoidStatisticsKernel
            )
        }
    }
}
