package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidThetaCenterHistoryBufferTest {
    @Test
    fun usesOneFrameNewerThetaThanF0WhenPhaseHistoryModeIsActive() {
        val history = S5MegpoidThetaCenterHistoryBuffer(historyDelayFrames = 2)

        val first = history.appendAndSelect(0.1f, 100f, true, false)
        val second = history.appendAndSelect(0.2f, 200f, true, false)
        val third = history.appendAndSelect(0.3f, 300f, true, false)

        assertEquals(0f, first.thetaCenterRadians, 0f)
        assertEquals(0f, first.fundamentalFrequencyHz, 0f)
        assertEquals(0.1f, second.thetaCenterRadians, 0f)
        assertEquals(0f, second.fundamentalFrequencyHz, 0f)
        assertEquals(0.2f, third.thetaCenterRadians, 0f)
        assertEquals(100f, third.fundamentalFrequencyHz, 0f)
        assertEquals(1, third.thetaReadSlot)
        assertEquals(0, third.frequencyReadSlot)
    }

    @Test
    fun alignsThetaToF0HistoryWhenPhaseHistoryFlagIsOff() {
        val history = S5MegpoidThetaCenterHistoryBuffer(historyDelayFrames = 2)
        repeat(3) { index ->
            history.appendAndSelect(
                rawThetaCenterRadians = (index + 1) / 10f,
                currentFrequencyHz = (index + 1) * 100f,
                phaseHistoryFlagAt1F71 = false,
                phaseOverrideFlagAtDb2 = false
            )
        }

        val selected = history.appendAndSelect(
            rawThetaCenterRadians = 0.4f,
            currentFrequencyHz = 400f,
            phaseHistoryFlagAt1F71 = false,
            phaseOverrideFlagAtDb2 = false
        )
        assertEquals(0.2f, selected.thetaCenterRadians, 0f)
        assertEquals(200f, selected.fundamentalFrequencyHz, 0f)
        assertEquals(selected.frequencyReadSlot, selected.thetaReadSlot)
    }

    @Test
    fun overrideFlagDisablesOneFrameNewerThetaSelection() {
        val history = S5MegpoidThetaCenterHistoryBuffer(historyDelayFrames = 1)
        history.appendAndSelect(0.15f, 150f, true, false)

        val selected = history.appendAndSelect(
            rawThetaCenterRadians = 0.25f,
            currentFrequencyHz = 250f,
            phaseHistoryFlagAt1F71 = true,
            phaseOverrideFlagAtDb2 = true
        )
        assertEquals(selected.frequencyReadSlot, selected.thetaReadSlot)
        assertEquals(0.15f, selected.thetaCenterRadians, 0f)
        assertEquals(150f, selected.fundamentalFrequencyHz, 0f)
    }

    @Test
    fun zeroDelayReadsTheJustWrittenFrameForEveryFlagCombination() {
        val history = S5MegpoidThetaCenterHistoryBuffer(historyDelayFrames = 0)

        val selected = history.appendAndSelect(
            rawThetaCenterRadians = 1.25f,
            currentFrequencyHz = 440f,
            phaseHistoryFlagAt1F71 = true,
            phaseOverrideFlagAtDb2 = false
        )

        assertEquals(1.25f, selected.thetaCenterRadians, 0f)
        assertEquals(440f, selected.fundamentalFrequencyHz, 0f)
        assertEquals(selected.writtenSlot, selected.thetaReadSlot)
        assertEquals(selected.writtenSlot, selected.frequencyReadSlot)
    }

    @Test
    fun wrapsAndResetsNativeSizedRing() {
        val history = S5MegpoidThetaCenterHistoryBuffer(historyDelayFrames = 1)
        repeat(4) { index ->
            history.appendAndSelect(index.toFloat(), 100f + index, false, false)
        }
        assertEquals(0, history.writeCursor)
        assertEquals(2, history.copyThetaHistory().size)

        history.reset()
        assertEquals(0, history.writeCursor)
        assertEquals(floatArrayOf(0f, 0f).toList(), history.copyThetaHistory().toList())
        assertEquals(floatArrayOf(0f, 0f).toList(), history.copyFrequencyHistory().toList())
    }

    @Test
    fun disabledPhaseBranchReturnsZeroThetaAndDoesNotAdvanceNativeHistoryRing() {
        val history = S5MegpoidThetaCenterHistoryBuffer(historyDelayFrames = 2)
        val first = history.appendAndSelect(
            rawThetaCenterRadians = 0.25f,
            currentFrequencyHz = 220f,
            phaseHistoryFlagAt1F71 = false,
            phaseOverrideFlagAtDb2 = false
        )
        assertEquals(0, first.writtenSlot)
        assertEquals(1, history.writeCursor)

        val disabled = history.selectWithoutHistory(
            currentFrequencyHz = 330f,
            phaseHistoryFlagAt1F71 = false,
            phaseOverrideFlagAtDb2 = false
        )
        assertEquals(0f, disabled.thetaCenterRadians, 0f)
        assertEquals(330f, disabled.fundamentalFrequencyHz, 0f)
        assertEquals(-1, disabled.writtenSlot)
        assertEquals(-1, disabled.thetaReadSlot)
        assertEquals(-1, disabled.frequencyReadSlot)
        assertEquals(1, history.writeCursor)

        val resumed = history.appendAndSelect(
            rawThetaCenterRadians = 0.5f,
            currentFrequencyHz = 440f,
            phaseHistoryFlagAt1F71 = false,
            phaseOverrideFlagAtDb2 = false
        )
        assertEquals(1, resumed.writtenSlot)
        assertEquals(2, history.writeCursor)
        assertEquals(0.25f, history.copyThetaHistory()[0], 0f)
    }

    @Test
    fun disabledPhaseBranchCannotContradictNativeB620EnableFlag() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidThetaCenterHistoryBuffer(1).selectWithoutHistory(
                currentFrequencyHz = 440f,
                phaseHistoryFlagAt1F71 = true,
                phaseOverrideFlagAtDb2 = false
            )
        }
    }

    @Test
    fun rejectsNegativeDelayAndNonFiniteControls() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidThetaCenterHistoryBuffer(historyDelayFrames = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidThetaCenterHistoryBuffer(0).appendAndSelect(
                Float.NaN, 440f, false, false
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidThetaCenterHistoryBuffer(0).appendAndSelect(
                0.1f, Float.NaN, false, false
            )
        }
    }
}
