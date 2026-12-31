package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidVsmPhonePanelActivationTest {
    private fun record(
        inputFeatures: Int,
        laneA: FloatArray,
        laneB: FloatArray,
        header: FloatArray = FloatArray(S5MegpoidVsmPhonePanelActivationRecord.HEADER_FLOATS)
    ): S5MegpoidVsmPhonePanelActivationRecord {
        val values = FloatArray(7 + inputFeatures * 2)
        header.copyInto(values)
        laneA.copyInto(values, destinationOffset = 7)
        laneB.copyInto(values, destinationOffset = 7 + inputFeatures)
        return S5MegpoidVsmPhonePanelActivationRecord(inputFeatures, values)
    }

    @Test
    fun interpolatesTheTwoKWideLanesUsingFrameStateOffset24() {
        val activation = record(
            inputFeatures = 3,
            laneA = floatArrayOf(2f, 4f, 6f),
            laneB = floatArrayOf(10f, 20f, 30f)
        )

        assertArrayEquals(
            floatArrayOf(6f, 12f, 18f),
            activation.copyInterpolatedActivation(-0.5f),
            0f
        )
        assertArrayEquals(
            floatArrayOf(2f, 4f, 6f),
            activation.copyInterpolatedActivation(0f),
            0f
        )
        assertArrayEquals(
            floatArrayOf(10f, 20f, 30f),
            activation.copyInterpolatedActivation(-1f),
            0f
        )
    }

    @Test
    fun zeroInitializedNativeSecondLaneMakesInterpolationAFrameScalar() {
        // FUN_18009e3c0 zeroes the complete row backing buffer before
        // Func_133d38ab writes lane A at offset +7. In this region path,
        // the second K-wide lane therefore stays zero.
        val activation = record(
            inputFeatures = 3,
            laneA = floatArrayOf(2f, -4f, 6f),
            laneB = floatArrayOf(0f, 0f, 0f)
        )

        assertArrayEquals(
            floatArrayOf(1f, -2f, 3f),
            activation.copyInterpolatedActivation(-0.5f),
            0f
        )
        assertArrayEquals(
            floatArrayOf(2f, -4f, 6f),
            activation.copyInterpolatedActivation(0f),
            0f
        )
        assertArrayEquals(
            floatArrayOf(0f, 0f, 0f),
            activation.copyInterpolatedActivation(-1f),
            0f
        )
    }

    @Test
    fun skipsExactlySevenHeaderFloatsAndPreservesExplicitPaddedTail() {
        val activation = record(
            inputFeatures = 3,
            laneA = floatArrayOf(1f, 2f, 3f),
            laneB = floatArrayOf(9f, 8f, 7f),
            header = floatArrayOf(100f, 101f, 102f, 103f, 104f, 105f, 106f)
        )

        assertArrayEquals(
            floatArrayOf(5f, 5f, 5f),
            activation.copyInterpolatedActivation(-0.5f),
            0f
        )
        assertArrayEquals(
            floatArrayOf(5f, 5f, 5f, 11f, 12f, 13f, 14f, 15f),
            activation.copyPaddedActivationWorkspace(
                blendControlAtFrameState24 = -0.5f,
                paddedTail = floatArrayOf(11f, 12f, 13f, 14f, 15f)
            ),
            0f
        )
    }

    @Test
    fun snapshotsOnlyTheFirstNativeActivationRowFromMultirowBackingBuffer() {
        val first = floatArrayOf(
            10f, 11f, 12f, 13f, 14f, 15f, 16f,
            1f, 2f,
            5f, 6f
        )
        val second = FloatArray(first.size) { 100f + it }
        val activation = S5MegpoidVsmPhonePanelActivationRecord(
            inputFeatures = 2,
            rowValues = first + second
        )

        assertEquals(first.size, activation.rowStride)
        assertArrayEquals(first, activation.copyRowValues(), 0f)
        assertArrayEquals(
            floatArrayOf(1f, 2f),
            activation.copyInterpolatedActivation(0f),
            0f
        )
    }

    @Test
    fun rejectsRecordStrideThatDoesNotMatchSevenPlusTwoK() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidVsmPhonePanelActivationRecord(
                inputFeatures = 2,
                rowValues = FloatArray(10)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidVsmPhonePanelActivationRecord(
                inputFeatures = 0,
                rowValues = FloatArray(7)
            )
        }
    }

    @Test
    fun defaultsTheRoundedUpNativeActivationTailToZero() {
        val activation = record(
            inputFeatures = 3,
            laneA = floatArrayOf(1f, 2f, 3f),
            laneB = floatArrayOf(7f, 8f, 9f)
        )

        assertArrayEquals(
            floatArrayOf(1f, 2f, 3f, 0f, 0f, 0f, 0f, 0f),
            activation.copyPaddedActivationWorkspace(0f),
            0f
        )
    }

    @Test
    fun rejectsPaddedTailWithIncorrectRoundedWidth() {
        val activation = record(
            inputFeatures = 3,
            laneA = floatArrayOf(1f, 2f, 3f),
            laneB = floatArrayOf(4f, 5f, 6f)
        )
        assertThrows(IllegalArgumentException::class.java) {
            activation.copyPaddedActivationWorkspace(
                blendControlAtFrameState24 = 0f,
                paddedTail = floatArrayOf(0f, 0f, 0f, 0f)
            )
        }
    }
}
