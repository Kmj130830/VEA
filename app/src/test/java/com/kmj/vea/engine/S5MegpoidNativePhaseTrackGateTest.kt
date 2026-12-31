package com.kmj.vea.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativePhaseTrackGateTest {
    @Test
    fun combinedNativePhaseTrackGateUsesAnyOfTheFourRenderRootBytes() {
        assertFalse(S5MegpoidNativePhaseTrackGate.DISABLED.phaseTrackingEnabled)
        assertFalse(S5MegpoidNativePhaseTrackGate.DISABLED.perStateTransformEnabled)

        val flags = listOf(
            S5MegpoidNativePhaseTrackGate(true, false, false, false),
            S5MegpoidNativePhaseTrackGate(false, true, false, false),
            S5MegpoidNativePhaseTrackGate(false, false, false, true),
            S5MegpoidNativePhaseTrackGate(false, false, true, true)
        )
        assertTrue(flags.all { it.phaseTrackingEnabled })
        assertTrue(flags[1].perStateTransformEnabled)
        assertFalse(flags[0].perStateTransformEnabled)
        assertFalse(flags[2].perStateTransformEnabled)
    }

    @Test
    fun loaderRejectsPlus1f72WithoutPlus1f73() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePhaseTrackGate(
                enabledAt1F70 = false,
                phaseHistoryFlagAt1F71 = false,
                enabledAt1F72 = true,
                enabledAt1F73 = false
            )
        }
        // The paired combination is accepted.
        assertTrue(
            S5MegpoidNativePhaseTrackGate(false, false, true, true)
                .phaseTrackingEnabled
        )
    }
}
