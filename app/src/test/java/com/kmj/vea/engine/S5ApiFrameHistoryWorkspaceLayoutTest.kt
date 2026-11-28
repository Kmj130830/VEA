package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameHistoryWorkspaceLayoutTest {
    @Test
    fun matchesNativeInitialAndPerStageRingGeometry() {
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 17,
            initialOperatorCount = 3,
            stageChannels = 32,
            stageInnerOperatorCount = 4,
            stageDelaySteps = intArrayOf(0, 1, 2, 3)
        )

        assertEquals(4, layout.stageCount)
        assertEquals(4, layout.ringSpecs.size - 1)
    }

    @Test
    fun constructsCorrectRingSpecsAndStageMappings() {
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 17,
            initialOperatorCount = 3,
            stageChannels = 5,
            stageInnerOperatorCount = 3,
            stageDelaySteps = intArrayOf(0, 1, 2)
        )
        assertEquals(24, layout.ringSpecs[0].slotStride)
        assertEquals(4, layout.ringSpecs[0].historySlots)

        assertEquals(8, layout.ringSpecs[1].slotStride)
        assertEquals(1, layout.ringSpecs[1].historySlots)
        // capacity = nextPowerOfTwo((innerOperatorCount - 1) * delayStep + 1)
        assertEquals(4, layout.ringSpecs[2].historySlots)
        assertEquals(8, layout.ringSpecs[3].historySlots)

        assertEquals(0, layout.stageDelayStep(0))
        assertEquals(1, layout.stageDelayStep(1))
        assertEquals(2, layout.stageDelayStep(2))
        assertEquals(1, layout.historyRingIndexForStage(0))
        assertEquals(2, layout.historyRingIndexForStage(1))
        assertEquals(3, layout.historyRingIndexForStage(2))
        assertEquals(2, layout.outputHistoryRingIndexAfterStage(0))
        assertEquals(3, layout.outputHistoryRingIndexAfterStage(1))
        assertEquals(null, layout.outputHistoryRingIndexAfterStage(2))
    }

    @Test
    fun createsWorkspaceUsingTheVerifiedRingSpecs() {
        val layout = S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
            initialInputFeatureCount = 1,
            initialOperatorCount = 1,
            stageChannels = 1,
            stageInnerOperatorCount = 1,
            stageDelaySteps = intArrayOf(0)
        )
        val workspace = layout.createWorkspace()

        assertEquals(2, workspace.ringCount)
        assertEquals(1, workspace.ringSpec(0).historySlots)
        assertEquals(1, workspace.ringSpec(1).historySlots)
    }

    @Test
    fun rejectsInvalidNativeCountsAndDelayValues() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(0, 1, 4, 2, intArrayOf(1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(4, 0, 4, 2, intArrayOf(1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(4, 2, 4, 0, intArrayOf(1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(4, 2, 4, 2, intArrayOf(-1))
        }
    }

    @Test
    fun rejectsCapacitiesThatCannotFitTheKotlinArrayLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameHistoryWorkspaceLayout.fromNativeFrameState(
                initialInputFeatureCount = 1,
                initialOperatorCount = 1 shl 30,
                stageChannels = 1,
                stageInnerOperatorCount = 2,
                stageDelaySteps = intArrayOf(Int.MAX_VALUE)
            )
        }
    }
}
