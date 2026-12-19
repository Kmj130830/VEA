package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeOverlapAddProcessorTest {
    @Test
    fun writesCurrentInverseFrameThenAddsHistoryAndAppliesWindow() {
        val fftSize = 8
        val history = FloatArray(4 * fftSize)
        // Previous frame occupies history slot 0. The current frame will be
        // written to slot 1 from the supplied pre-overlap values.
        for (i in 0 until fftSize) {
            history[0 * fftSize + i] = (i + 1) * 100f
        }
        val output = floatArrayOf(9f, 9f, 9f, 9f, 123f, 124f)

        val result = S5MegpoidNativeOverlapAddProcessor.processFrame(
            frameValuesToOverlap = FloatArray(fftSize) { (it + 1).toFloat() },
            normalizedInverseFrame = FloatArray(fftSize) { 2f },
            outputFrame = output,
            outputWindow = floatArrayOf(0.5f, 1f, 2f, -1f),
            historyRing = history,
            frameSampleCount = 4,
            overlapHalfLimit = 4,
            fftSize = fftSize,
            alignmentOffset = 1,
            overlapFrameCount = 2,
            historyFrameCursor = 1u,
            historyFrameMask = 3u
        )

        assertEquals(2u, result.cursorAfterAppend)
        assertEquals(1u, result.currentFrameWriteSlot)
        assertEquals(8, result.addedSampleCount)
        assertEquals(2, result.ranges.size)
        assertEquals(0, result.ranges[0].historySampleStart)
        assertEquals(4, result.ranges[1].historySampleStart)
        assertArrayEquals(
            floatArrayOf(2f, 4f, 6f, 8f, 10f, 12f, 14f, 16f),
            history.copyOfRange(fftSize, fftSize * 2),
            0f
        )
        assertArrayEquals(
            floatArrayOf(51f, 204f, 612f, -408f, 123f, 124f),
            output,
            0f
        )
    }

    @Test
    fun wrapsUnsignedFrameCursorBeforeSelectingCurrentSlot() {
        val fftSize = 4
        val history = FloatArray(4 * fftSize)
        val output = FloatArray(fftSize)

        val result = S5MegpoidNativeOverlapAddProcessor.processFrame(
            frameValuesToOverlap = FloatArray(fftSize) { 1f },
            normalizedInverseFrame = FloatArray(fftSize) { 3f },
            outputFrame = output,
            outputWindow = FloatArray(fftSize) { 1f },
            historyRing = history,
            frameSampleCount = 0,
            overlapHalfLimit = 0,
            fftSize = fftSize,
            alignmentOffset = 0,
            overlapFrameCount = 0,
            historyFrameCursor = UInt.MAX_VALUE,
            historyFrameMask = 3u
        )

        assertEquals(3u, result.currentFrameWriteSlot)
        assertEquals(0u, result.cursorAfterAppend)
        assertArrayEquals(FloatArray(fftSize) { 3f }, history.copyOfRange(3 * fftSize, 4 * fftSize), 0f)
    }

    @Test
    fun rejectsHistoryStorageShorterThanDeclaredNativeRingGeometry() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeOverlapAddProcessor.processFrame(
                frameValuesToOverlap = FloatArray(8),
                normalizedInverseFrame = FloatArray(8),
                outputFrame = FloatArray(4),
                outputWindow = FloatArray(4),
                historyRing = FloatArray(31),
                frameSampleCount = 4,
                overlapHalfLimit = 4,
                fftSize = 8,
                alignmentOffset = 1,
                overlapFrameCount = 2,
                historyFrameCursor = 0u,
                historyFrameMask = 3u
            )
        }
    }

    @Test
    fun rejectsShortFrameAndOutputWindowBuffers() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeOverlapAddProcessor.processFrame(
                frameValuesToOverlap = FloatArray(7),
                normalizedInverseFrame = FloatArray(8),
                outputFrame = FloatArray(4),
                outputWindow = FloatArray(4),
                historyRing = FloatArray(32),
                frameSampleCount = 4,
                overlapHalfLimit = 4,
                fftSize = 8,
                alignmentOffset = 1,
                overlapFrameCount = 2,
                historyFrameCursor = 0u,
                historyFrameMask = 3u
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeOverlapAddProcessor.processFrame(
                frameValuesToOverlap = FloatArray(8),
                normalizedInverseFrame = FloatArray(8),
                outputFrame = FloatArray(4),
                outputWindow = FloatArray(3),
                historyRing = FloatArray(32),
                frameSampleCount = 4,
                overlapHalfLimit = 4,
                fftSize = 8,
                alignmentOffset = 1,
                overlapFrameCount = 2,
                historyFrameCursor = 0u,
                historyFrameMask = 3u
            )
        }
    }
}
