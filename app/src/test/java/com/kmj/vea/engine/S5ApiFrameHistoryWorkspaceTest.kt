package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameHistoryWorkspaceTest {
    @Test
    fun keepsInputAndIntermediateRingsIndependent() {
        val workspace = S5ApiFrameHistoryWorkspace(
            listOf(S5ApiFrameHistoryRingSpec(2, 4, 4), S5ApiFrameHistoryRingSpec(1, 1, 2))
        )
        workspace.append(0, floatArrayOf(1f, 2f))
        workspace.append(0, floatArrayOf(3f, 4f))
        workspace.append(1, floatArrayOf(9f))
        assertEquals(2L, workspace.cursor(0))
        assertEquals(1L, workspace.cursor(1))
        assertArrayEquals(floatArrayOf(3f, 4f), workspace.readDelayed(0, 0), 0f)
        assertArrayEquals(floatArrayOf(1f, 2f), workspace.readDelayed(0, 1), 0f)
        assertArrayEquals(floatArrayOf(9f), workspace.readDelayed(1, 0), 0f)
        assertArrayEquals(floatArrayOf(0f), workspace.readDelayed(1, 1), 0f)
    }

    @Test
    fun snapshotsSeveralOperatorInputsFromOneAtomicAppend() {
        val workspace = S5ApiFrameHistoryWorkspace(listOf(S5ApiFrameHistoryRingSpec(2, 2, 4)))
        workspace.append(0, floatArrayOf(1f, 10f))
        val snapshot = workspace.appendAndReadDelayed(0, floatArrayOf(2f, 20f), 3)
        assertEquals(1L, snapshot.writeSequence)
        assertEquals(3, snapshot.frameCount)
        assertEquals(2, snapshot.featureWidth)
        assertEquals(1, snapshot.delayStep)
        assertArrayEquals(floatArrayOf(2f, 20f), snapshot.delayedFrame(0), 0f)
        assertArrayEquals(floatArrayOf(1f, 10f), snapshot.delayedFrame(1), 0f)
        assertArrayEquals(floatArrayOf(0f, 0f), snapshot.delayedFrame(2), 0f)
        val first = snapshot.delayedFrame(0)
        first[0] = -100f
        assertArrayEquals(floatArrayOf(2f, 20f), snapshot.delayedFrame(0), 0f)
    }

    @Test
    fun nestedStageOperatorsUseTheExternalPerStageDelayStep() {
        val workspace = S5ApiFrameHistoryWorkspace(listOf(S5ApiFrameHistoryRingSpec(1, 1, 8)))
        workspace.append(0, floatArrayOf(1f))
        workspace.append(0, floatArrayOf(2f))
        workspace.append(0, floatArrayOf(3f))
        val snapshot = workspace.appendAndReadDelayedWithStep(0, floatArrayOf(4f), 4, 2)
        assertEquals(2, snapshot.delayStep)
        assertArrayEquals(floatArrayOf(4f), snapshot.delayedFrame(0), 0f)
        assertArrayEquals(floatArrayOf(2f), snapshot.delayedFrame(1), 0f)
        assertArrayEquals(floatArrayOf(0f), snapshot.delayedFrame(2), 0f)
        assertArrayEquals(floatArrayOf(0f), snapshot.delayedFrame(3), 0f)
    }

    @Test
    fun zeroDelayStepMakesEveryOperatorReadTheNewestFrame() {
        val workspace = S5ApiFrameHistoryWorkspace(listOf(S5ApiFrameHistoryRingSpec(1, 1, 4)))
        val snapshot = workspace.appendAndReadDelayedWithStep(0, floatArrayOf(7f), 3, 0)
        assertEquals(0, snapshot.delayStep)
        repeat(3) { assertArrayEquals(floatArrayOf(7f), snapshot.delayedFrame(it), 0f) }
    }

    @Test
    fun steppedReadsRemainCorrectAcrossRingWraparound() {
        val workspace = S5ApiFrameHistoryWorkspace(listOf(S5ApiFrameHistoryRingSpec(1, 1, 8)))
        repeat(8) { workspace.append(0, floatArrayOf((it + 1).toFloat())) }
        val snapshot = workspace.appendAndReadDelayedWithStep(0, floatArrayOf(9f), 4, 2)
        assertArrayEquals(floatArrayOf(9f), snapshot.delayedFrame(0), 0f)
        assertArrayEquals(floatArrayOf(7f), snapshot.delayedFrame(1), 0f)
        assertArrayEquals(floatArrayOf(5f), snapshot.delayedFrame(2), 0f)
        assertArrayEquals(floatArrayOf(3f), snapshot.delayedFrame(3), 0f)
    }

    @Test
    fun rejectsNegativeStageDelayStepsAndOperatorIndices() {
        val workspace = S5ApiFrameHistoryWorkspace(listOf(S5ApiFrameHistoryRingSpec(1, 1, 4)))
        assertThrows(IllegalArgumentException::class.java) {
            workspace.readDelayedWithStep(0, operatorIndex = 0, delayStep = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            workspace.appendAndReadDelayedWithStep(0, floatArrayOf(1f), 2, -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            workspace.readDelayedWithStep(0, operatorIndex = -1, delayStep = 1)
        }
    }

    @Test
    fun supportsNativeOneSlotHistoryWhenMaximumAgeIsZero() {
        val workspace = S5ApiFrameHistoryWorkspace(listOf(S5ApiFrameHistoryRingSpec(2, 8, 1)))
        val snapshot = workspace.appendAndReadDelayedWithStep(
            ringIndex = 0,
            frame = floatArrayOf(7f, 9f),
            delayedFrameCount = 4,
            delayStep = 0
        )
        repeat(4) { index ->
            assertArrayEquals(floatArrayOf(7f, 9f), snapshot.delayedFrame(index), 0f)
        }
        assertEquals(1, workspace.ringSpec(0).historySlots)
    }

    @Test
    fun resetsAllRingsAndTheirCursorsTogether() {
        val workspace = S5ApiFrameHistoryWorkspace(
            listOf(S5ApiFrameHistoryRingSpec(1, 1, 2), S5ApiFrameHistoryRingSpec(2, 3, 4))
        )
        workspace.append(0, floatArrayOf(7f))
        workspace.append(1, floatArrayOf(8f, 9f))
        workspace.reset()
        assertArrayEquals(longArrayOf(0L, 0L), workspace.copyCursors())
        assertArrayEquals(floatArrayOf(0f), workspace.readDelayed(0, 0), 0f)
        assertArrayEquals(floatArrayOf(0f, 0f), workspace.readDelayed(1, 0), 0f)
    }

    @Test
    fun validatesRingGeometryAndWorkspaceIndices() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameHistoryRingSpec(3, 2, 4)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameHistoryRingSpec(1, 1, 3)
        }
        assertThrows(IllegalArgumentException::class.java) { S5ApiFrameHistoryWorkspace(emptyList()) }
        val workspace = S5ApiFrameHistoryWorkspace(listOf(S5ApiFrameHistoryRingSpec(1, 1, 2)))
        assertThrows(IllegalArgumentException::class.java) { workspace.append(1, floatArrayOf(1f)) }
        assertThrows(IllegalArgumentException::class.java) { workspace.readDelayed(0, -1) }
        assertThrows(IllegalArgumentException::class.java) { workspace.append(0, floatArrayOf(1f, 2f)) }
    }
}
