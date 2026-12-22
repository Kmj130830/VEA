package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidPhonePanelProjectionTest {
    private fun half(value: Float): Short {
        val floatBits = value.toRawBits()
        val sign = (floatBits ushr 16) and 0x8000
        val exponent = ((floatBits ushr 23) and 0xff) - 127 + 15
        val fraction = floatBits and 0x7fffff
        if (exponent <= 0) {
            if (exponent < -10) return sign.toShort()
            val mantissa = (fraction or 0x800000) ushr (1 - exponent)
            val rounded = (mantissa + 0x1000) ushr 13
            return (sign or rounded).toShort()
        }
        if (exponent >= 31) {
            return (sign or 0x7c00 or if (fraction == 0) 0 else 0x0200).toShort()
        }
        val roundedFraction = (fraction + 0x1000) ushr 13
        return (sign or (exponent shl 10) or (roundedFraction and 0x03ff)).toShort()
    }

    @Test
    fun convertsFloat32ProjectionRowsWithNearestEvenAndZeroPadding() {
        val shape = S5MegpoidPhonePanelProjectionShape(
            panelWidth = 2,
            positions = 1,
            inputFeatures = 3
        )
        val weights = S5MegpoidPhonePanelHalfProjectionWeights.fromFloat32Rows(
            shape = shape,
            float32Rows = floatArrayOf(
                1f, -2f, 0.5f,
                1.00048828125f, 1.00146484375f, -0.5f
            )
        )
        val halfBits = weights.copyHalfBits()

        assertEquals(2 * 8, halfBits.size)
        assertEquals(0x3c00.toShort(), halfBits[0])
        assertEquals(0xc000.toShort(), halfBits[1])
        assertEquals(0x3800.toShort(), halfBits[2])
        for (index in 3 until 8) assertEquals(0.toShort(), halfBits[index])

        // Halfway between 1.0 and the next value rounds to even 1.0.
        assertEquals(0x3c00.toShort(), halfBits[8])
        // Halfway between odd 0x3c01 and even 0x3c02 rounds upward to 0x3c02.
        assertEquals(0x3c02.toShort(), halfBits[9])
        assertEquals(0xb800.toShort(), halfBits[10])
        for (index in 11 until 16) assertEquals(0.toShort(), halfBits[index])
    }

    @Test
    fun floatToBinary16MatchesNearestEvenSubnormalAndSpecialValueCases() {
        assertEquals(
            0x3c00.toShort(),
            S5MegpoidPhonePanelProjectionReference.floatToBinary16(1.00048828125f)
        )
        assertEquals(
            0x3c02.toShort(),
            S5MegpoidPhonePanelProjectionReference.floatToBinary16(1.00146484375f)
        )
        assertEquals(
            0x0001.toShort(),
            S5MegpoidPhonePanelProjectionReference.floatToBinary16(5.9604645e-8f)
        )
        assertEquals(
            0x0000.toShort(),
            S5MegpoidPhonePanelProjectionReference.floatToBinary16(2.9802322e-8f)
        )
        assertEquals(
            0x7c00.toShort(),
            S5MegpoidPhonePanelProjectionReference.floatToBinary16(Float.POSITIVE_INFINITY)
        )
        assertTrue(
            (S5MegpoidPhonePanelProjectionReference.floatToBinary16(Float.NaN).toInt() and 0x7c00) ==
                0x7c00
        )
    }

    @Test
    fun decodesBinary16NormalSubnormalInfinityAndNanValues() {
        assertEquals(1f, S5MegpoidPhonePanelProjectionReference.binary16ToFloat(0x3c00.toShort()), 0f)
        assertEquals(-2f, S5MegpoidPhonePanelProjectionReference.binary16ToFloat(0xc000.toShort()), 0f)
        assertEquals(
            5.9604645e-8f,
            S5MegpoidPhonePanelProjectionReference.binary16ToFloat(0x0001.toShort()),
            0f
        )
        assertTrue(
            S5MegpoidPhonePanelProjectionReference.binary16ToFloat(0x7c00.toShort()).isInfinite()
        )
        assertTrue(
            S5MegpoidPhonePanelProjectionReference.binary16ToFloat(0x7e00.toShort()).isNaN()
        )
    }

    @Test
    fun computesPanelWidthTimesPositionsOutputRowsAndIgnoresPaddedWeightTail() {
        val shape = S5MegpoidPhonePanelProjectionShape(
            panelWidth = 2,
            positions = 2,
            inputFeatures = 3
        )
        assertEquals(4, shape.outputCount)
        assertEquals(8, shape.paddedInputFeatures)

        val rows = listOf(
            floatArrayOf(0.5f, 1f, -1f),
            floatArrayOf(1.5f, -1f, 0.5f),
            floatArrayOf(0f, 0.25f, 2f),
            floatArrayOf(-1f, 0f, 1f)
        )
        val weights = ShortArray(shape.outputCount * shape.paddedInputFeatures)
        for (row in rows.indices) {
            for (column in 0 until shape.inputFeatures) {
                weights[row * shape.paddedInputFeatures + column] = half(rows[row][column])
            }
            for (column in shape.inputFeatures until shape.paddedInputFeatures) {
                // Padding is outside K and must not contribute to the dot product.
                weights[row * shape.paddedInputFeatures + column] = half(1000f)
            }
        }

        val output = S5MegpoidPhonePanelProjectionReference.project(
            weights = S5MegpoidPhonePanelHalfProjectionWeights(shape, weights),
            activationWorkspace = floatArrayOf(2f, 4f, 3f, 0f, 0f, 0f, 0f, 0f)
        )

        assertEquals(4, output.size)
        assertEquals(2f, output[0], 0.0001f)
        assertEquals(0.5f, output[1], 0.0001f)
        assertEquals(7f, output[2], 0.0001f)
        assertEquals(1f, output[3], 0.0001f)
    }

    @Test
    fun addsOptionalLaneBeforeApplyingTanh() {
        val shape = S5MegpoidPhonePanelProjectionShape(
            panelWidth = 2,
            positions = 2,
            inputFeatures = 2
        )
        val weights = ShortArray(shape.outputCount * shape.paddedInputFeatures)
        for (row in 0 until shape.outputCount) {
            weights[row * shape.paddedInputFeatures] = half(1f)
        }
        val output = S5MegpoidPhonePanelProjectionReference.project(
            weights = S5MegpoidPhonePanelHalfProjectionWeights(shape, weights),
            activationWorkspace = floatArrayOf(2f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
            additiveLaneEnabled = true,
            additiveLane = floatArrayOf(10f, 20f, 30f, 40f),
            tanhEnabled = true
        )

        assertEquals(kotlin.math.tanh(12.0).toFloat(), output[0], 1.0e-6f)
        assertEquals(kotlin.math.tanh(22.0).toFloat(), output[1], 1.0e-6f)
        assertEquals(kotlin.math.tanh(32.0).toFloat(), output[2], 1.0e-6f)
        assertEquals(kotlin.math.tanh(42.0).toFloat(), output[3], 1.0e-6f)
    }

    @Test
    fun skipsAnAbsentOptionalLaneAndIgnoresLaneWhenFlagIsOff() {
        val shape = S5MegpoidPhonePanelProjectionShape(1, 2, 1)
        val weights = ShortArray(shape.outputCount * shape.paddedInputFeatures)
        for (row in 0 until shape.outputCount) {
            weights[row * shape.paddedInputFeatures] = half(2f)
            for (column in 1 until shape.paddedInputFeatures) {
                weights[row * shape.paddedInputFeatures + column] = half(999f)
            }
        }
        val projectionWeights = S5MegpoidPhonePanelHalfProjectionWeights(shape, weights)

        val absent = S5MegpoidPhonePanelProjectionReference.project(
            weights = projectionWeights,
            activationWorkspace = floatArrayOf(3f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
            additiveLaneEnabled = true,
            additiveLane = null
        )
        assertEquals(6f, absent[0], 0f)
        assertEquals(6f, absent[1], 0f)

        val disabled = S5MegpoidPhonePanelProjectionReference.project(
            weights = projectionWeights,
            activationWorkspace = floatArrayOf(3f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
            additiveLaneEnabled = false,
            additiveLane = floatArrayOf(100f, 100f)
        )
        assertEquals(6f, disabled[0], 0f)
        assertEquals(6f, disabled[1], 0f)
    }

    @Test
    fun includesTheNativePaddedActivationTailInEachDotProduct() {
        val shape = S5MegpoidPhonePanelProjectionShape(
            panelWidth = 1,
            positions = 1,
            inputFeatures = 1
        )
        val weights = ShortArray(shape.paddedInputFeatures).apply {
            this[0] = half(1f)
            this[1] = half(2f)
        }

        val output = S5MegpoidPhonePanelProjectionReference.project(
            weights = S5MegpoidPhonePanelHalfProjectionWeights(shape, weights),
            activationWorkspace = floatArrayOf(3f, 4f, 0f, 0f, 0f, 0f, 0f, 0f)
        )

        // The core receives K=1, but FUN_180131220 reads roundUp(K, 8)
        // activation values from the +0x1a8 workspace.
        assertEquals(11f, output.single(), 0f)
    }

    @Test
    fun rejectsMismatchedWeightActivationAndAdditiveDimensions() {
        val shape = S5MegpoidPhonePanelProjectionShape(1, 2, 2)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidPhonePanelHalfProjectionWeights(shape, ShortArray(3))
        }
        val weights = S5MegpoidPhonePanelHalfProjectionWeights(
            shape,
            ShortArray(shape.outputCount * shape.paddedInputFeatures)
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidPhonePanelProjectionReference.project(
                weights = weights,
                activationWorkspace = floatArrayOf(1f)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidPhonePanelProjectionReference.project(
                weights = weights,
                activationWorkspace = floatArrayOf(1f, 1f, 0f, 0f, 0f, 0f, 0f, 0f),
                additiveLaneEnabled = true,
                additiveLane = floatArrayOf(1f)
            )
        }
    }
}
