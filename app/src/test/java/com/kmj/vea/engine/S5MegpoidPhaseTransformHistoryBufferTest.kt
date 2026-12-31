package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidPhaseTransformHistoryBufferTest {
    @Test
    fun appendsMultipleFramesAndReturnsChronologicalRetainedWindow() {
        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 7)

        val first = history.appendFrame(floatArrayOf(0f, 1f, 2f))
        val second = history.appendFrame(floatArrayOf(3f, 4f, 5f, 6f))

        assertEquals(0L, first.startCursorSamples)
        assertEquals(3L, first.endCursorSamples)
        assertEquals(3, first.frameSampleCount)
        assertEquals(3L, first.totalSamplesWritten)

        assertEquals(3L, second.startCursorSamples)
        assertEquals(7L, second.endCursorSamples)
        assertEquals(4, second.frameSampleCount)
        assertEquals(7L, second.totalSamplesWritten)

        assertEquals(7L, history.writeCursorSamples)
        assertEquals(7L, history.totalSamplesWritten)
        assertArrayEquals(
            floatArrayOf(0f, 1f, 2f, 3f, 4f, 5f, 6f),
            history.copyRetainedHistoryOldestToNewest(),
            0f
        )
    }

    @Test
    fun wrapsPhysicalRingWhilePreservingLogicalSampleCursor() {
        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 3)

        history.appendFrame(floatArrayOf(10f, 11f, 12f))
        val appended = history.appendFrame(floatArrayOf(13f, 14f, 15f))

        assertEquals(3L, appended.startCursorSamples)
        assertEquals(6L, appended.endCursorSamples)
        assertEquals(6L, history.writeCursorSamples)
        assertEquals(6L, history.totalSamplesWritten)
        assertArrayEquals(
            floatArrayOf(12f, 13f, 14f, 15f),
            history.copyRetainedHistoryOldestToNewest(),
            0f
        )
        assertArrayEquals(
            floatArrayOf(14f, 15f, 12f, 13f),
            history.copyPhysicalRing(),
            0f
        )
    }

    @Test
    fun frameLongerThanRingRetainsOnlyItsNewestSamples() {
        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 1)

        history.appendFrame(floatArrayOf(1f, 2f, 3f, 4f, 5f))

        assertEquals(5L, history.writeCursorSamples)
        assertEquals(5L, history.totalSamplesWritten)
        assertArrayEquals(
            floatArrayOf(4f, 5f),
            history.copyRetainedHistoryOldestToNewest(),
            0f
        )
    }

    @Test
    fun resetClearsRingAndBothLogicalCounters() {
        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 3)
        history.appendFrame(floatArrayOf(1f, 2f, 3f, 4f, 5f))

        history.reset()

        assertEquals(0L, history.writeCursorSamples)
        assertEquals(0L, history.totalSamplesWritten)
        assertArrayEquals(FloatArray(4), history.copyPhysicalRing(), 0f)
        assertArrayEquals(FloatArray(0), history.copyRetainedHistoryOldestToNewest(), 0f)
    }

    @Test
    fun rejectsNonPowerOfTwoMasksAndInvalidFrames() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidPhaseTransformHistoryBuffer(historyMask = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidPhaseTransformHistoryBuffer(historyMask = 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidPhaseTransformHistoryBuffer(historyMask = Int.MAX_VALUE)
        }

        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 3)
        assertThrows(IllegalArgumentException::class.java) {
            history.appendFrame(floatArrayOf())
        }
        assertThrows(IllegalArgumentException::class.java) {
            history.appendFrame(floatArrayOf(1f, Float.NaN))
        }
        assertEquals(0L, history.totalSamplesWritten)
    }

    @Test
    fun resolvesNativeLagWindowFromCursorAndSelector() {
        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 15)
        history.appendFrame(floatArrayOf(0f, 1f, 2f, 3f))
        history.appendFrame(floatArrayOf(4f, 5f, 6f, 7f))

        val window = history.resolveNativeLagWindow(
            frameSampleCount = 4,
            outputTrackLength = 4,
            selector = 0,
            lagFrameControl = 0,
            lagSampleOffset = 0,
            referenceSampleOffset = 0
        )

        assertEquals(4L, window.historyStartSample)
        assertEquals(4L, window.referenceSampleCandidate)
        assertEquals(4L, window.referenceSampleIndex)
        assertEquals(8L, window.cursorAfterFrameSamples)
        assertEquals(4, window.outputTrackLength)
    }

    @Test
    fun appliesNativeLagAndSampleOffsetsBeforeReferenceLookup() {
        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 15)
        history.appendFrame(floatArrayOf(0f, 1f, 2f, 3f))
        history.appendFrame(floatArrayOf(4f, 5f, 6f, 7f))
        history.appendFrame(floatArrayOf(8f, 9f, 10f, 11f))

        val window = history.resolveNativeLagWindow(
            frameSampleCount = 4,
            outputTrackLength = 6,
            selector = 1,
            lagFrameControl = 1,
            lagSampleOffset = 2,
            referenceSampleOffset = 1
        )

        assertEquals(6L, window.historyStartSample)
        assertEquals(7L, window.referenceSampleCandidate)
        assertEquals(7L, window.referenceSampleIndex)
        assertEquals(12L, window.cursorAfterFrameSamples)
        assertEquals(6, window.outputTrackLength)
    }

    @Test
    fun acceptsLogicallyInRangeReferenceEvenWhenItsPhysicalSlotWasOverwritten() {
        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 3)
        history.appendFrame(floatArrayOf(0f, 1f, 2f, 3f))
        history.appendFrame(floatArrayOf(4f, 5f, 6f, 7f))

        val window = history.resolveNativeLagWindow(
            frameSampleCount = 4,
            outputTrackLength = 4,
            selector = -1,
            lagFrameControl = 0,
            lagSampleOffset = 0,
            referenceSampleOffset = 0
        )

        // Native validity checks use [0, cursor), not the retained-window size.
        assertEquals(0L, window.historyStartSample)
        assertEquals(0L, window.referenceSampleIndex)
        assertEquals(8L, window.cursorAfterFrameSamples)
        assertArrayEquals(floatArrayOf(4f, 5f, 6f, 7f), history.copyPhysicalRing(), 0f)
    }

    @Test
    fun keepsInvalidNativeReferenceUnavailableInsteadOfWrappingItIntoRing() {
        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 7)
        history.appendFrame(floatArrayOf(0f, 1f, 2f, 3f))

        val window = history.resolveNativeLagWindow(
            frameSampleCount = 4,
            outputTrackLength = 4,
            selector = -1,
            lagFrameControl = 0,
            lagSampleOffset = 0,
            referenceSampleOffset = 0
        )

        assertEquals(-4L, window.historyStartSample)
        assertEquals(-4L, window.referenceSampleCandidate)
        assertEquals(null, window.referenceSampleIndex)
        assertEquals(4L, window.cursorAfterFrameSamples)
    }

    @Test
    fun buildsPhaseDifferencesAgainstSelectedHistoricalReference() {
        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 15)
        history.appendFrame(floatArrayOf(0f, 1f, 2f, 3f))
        history.appendFrame(floatArrayOf(4f, 5f, 6f, 7f))

        val track = history.buildNativePhaseDifferenceTrack(
            frameSampleCount = 4,
            outputTrackLength = 4,
            selector = 0,
            lagFrameControl = 0,
            lagSampleOffset = 0,
            referenceSampleOffset = 0
        )

        assertEquals(4f, track.referencePhaseRadians, 0f)
        assertEquals(true, track.referenceWasAvailable)
        assertEquals(4, track.validPhaseSampleCount)
        assertArrayEquals(floatArrayOf(0f, 1f, 2f, 3f), track.phaseDifferencesRadians, 0f)
    }

    @Test
    fun usesZeroReferenceAndZeroFillsOutputOutsideLogicalHistory() {
        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 7)
        history.appendFrame(floatArrayOf(10f, 11f, 12f, 13f))

        val track = history.buildNativePhaseDifferenceTrack(
            frameSampleCount = 4,
            outputTrackLength = 8,
            selector = -1,
            lagFrameControl = 0,
            lagSampleOffset = 0,
            referenceSampleOffset = 0
        )

        assertEquals(0f, track.referencePhaseRadians, 0f)
        assertEquals(false, track.referenceWasAvailable)
        assertEquals(4, track.validPhaseSampleCount)
        assertArrayEquals(
            floatArrayOf(0f, 0f, 0f, 0f, 10f, 11f, 12f, 13f),
            track.phaseDifferencesRadians,
            0f
        )
    }

    @Test
    fun readsNativeRingSlotEvenWhenLogicalSampleWasOverwritten() {
        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 3)
        history.appendFrame(floatArrayOf(0f, 1f, 2f, 3f))
        history.appendFrame(floatArrayOf(4f, 5f, 6f, 7f))

        val track = history.buildNativePhaseDifferenceTrack(
            frameSampleCount = 4,
            outputTrackLength = 4,
            selector = -1,
            lagFrameControl = 0,
            lagSampleOffset = 0,
            referenceSampleOffset = 0
        )

        assertEquals(4f, track.referencePhaseRadians, 0f)
        assertEquals(true, track.referenceWasAvailable)
        assertEquals(4, track.validPhaseSampleCount)
        assertArrayEquals(floatArrayOf(0f, 1f, 2f, 3f), track.phaseDifferencesRadians, 0f)
    }

    @Test
    fun appliesNativeLagOffsetsToPhaseDifferenceSamples() {
        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 15)
        history.appendFrame(floatArrayOf(0f, 1f, 2f, 3f))
        history.appendFrame(floatArrayOf(4f, 5f, 6f, 7f))
        history.appendFrame(floatArrayOf(8f, 9f, 10f, 11f))

        val track = history.buildNativePhaseDifferenceTrack(
            frameSampleCount = 4,
            outputTrackLength = 6,
            selector = 1,
            lagFrameControl = 1,
            lagSampleOffset = 2,
            referenceSampleOffset = 1
        )

        assertEquals(7f, track.referencePhaseRadians, 0f)
        assertEquals(6, track.validPhaseSampleCount)
        assertArrayEquals(
            floatArrayOf(-1f, 0f, 1f, 2f, 3f, 4f),
            track.phaseDifferencesRadians,
            0f
        )
    }

    @Test
    fun acceptsSingleSlotNativeMask() {
        val history = S5MegpoidPhaseTransformHistoryBuffer(historyMask = 0)
        history.appendFrame(floatArrayOf(1f, 2f, 3f))

        assertArrayEquals(floatArrayOf(3f), history.copyRetainedHistoryOldestToNewest(), 0f)
        assertArrayEquals(floatArrayOf(3f), history.copyPhysicalRing(), 0f)
        assertEquals(3L, history.writeCursorSamples)
    }
}
