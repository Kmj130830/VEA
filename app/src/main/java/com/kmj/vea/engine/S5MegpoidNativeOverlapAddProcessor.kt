package com.kmj.vea.engine

/**
 * Executes the sample-level overlap-history write and overlap-add stages
 * recovered from FUN_18012C740.
 *
 * The caller owns the native +0x78 history storage and supplies its geometry.
 * No allocation size or lifetime is guessed by this helper.
 */
object S5MegpoidNativeOverlapAddProcessor {
    fun processFrame(
        frameValuesToOverlap: FloatArray,
        normalizedInverseFrame: FloatArray,
        outputFrame: FloatArray,
        outputWindow: FloatArray,
        historyRing: FloatArray,
        frameSampleCount: Int,
        overlapHalfLimit: Int,
        fftSize: Int,
        alignmentOffset: Int,
        overlapFrameCount: Int,
        historyFrameCursor: UInt,
        historyFrameMask: UInt
    ): S5MegpoidNativeOverlapAddResult {
        require(frameSampleCount >= 0) {
            "Native output frame sample count cannot be negative."
        }
        require(fftSize > 0) {
            "Native inverse FFT size must be positive."
        }
        require(frameValuesToOverlap.size >= fftSize) {
            "Native pre-overlap frame-value buffer is shorter than fftSize."
        }
        require(normalizedInverseFrame.size >= fftSize) {
            "Native normalized inverse frame is shorter than fftSize."
        }
        require(outputFrame.size >= frameSampleCount) {
            "Native output frame buffer is shorter than frameSampleCount."
        }
        require(outputWindow.size >= frameSampleCount) {
            "Native output window is shorter than frameSampleCount."
        }
        require(historyFrameMask != UInt.MAX_VALUE &&
            ((historyFrameMask + 1u) and historyFrameMask) == 0u
        ) {
            "Native overlap ring mask must be capacity - 1 for a power-of-two ring."
        }
        require(overlapHalfLimit >= 0 && overlapFrameCount >= 0) {
            "Native overlap limits cannot be negative."
        }

        val historyCapacity = historyFrameMask.toLong() + 1L
        val requiredHistoryValues = Math.multiplyExact(historyCapacity, fftSize.toLong())
        require(requiredHistoryValues <= historyRing.size.toLong()) {
            "Native overlap history ring is shorter than capacity * fftSize."
        }

        // C740 first multiplies its frame-value vector by the normalized
        // inverse-transform output and stores one complete FFT frame.
        val writeSlot = historyFrameCursor and historyFrameMask
        val writeBase = Math.multiplyExact(writeSlot.toLong(), fftSize.toLong()).toInt()
        for (sampleIndex in 0 until fftSize) {
            historyRing[writeBase + sampleIndex] =
                frameValuesToOverlap[sampleIndex] * normalizedInverseFrame[sampleIndex]
        }

        // Native stores the frame cursor as uint32 and increments once here.
        val cursorAfterAppend = historyFrameCursor + 1u

        // The native call to FUN_18000FA00 clears only the output frame prefix.
        S5MegpoidNativeWaveformFrameClearer.clearZeroInPlace(
            outputFrame,
            frameSampleCount
        )

        val ranges = S5MegpoidNativeOverlapAddRangePlanner.buildPlans(
            frameSampleCount = frameSampleCount,
            overlapHalfLimit = overlapHalfLimit,
            fftSize = fftSize,
            alignmentOffset = alignmentOffset,
            overlapFrameCount = overlapFrameCount,
            writeCursorAfterAppend = cursorAfterAppend,
            historyFrameMask = historyFrameMask
        )

        var addedSampleCount = 0
        for (range in ranges) {
            val historyBase = Math.multiplyExact(
                range.historyFrameSlot.toLong(),
                fftSize.toLong()
            ).toInt()
            for (sampleOffset in 0 until range.sampleCount) {
                val historyIndex = Math.addExact(
                    historyBase,
                    Math.addExact(range.historySampleStart, sampleOffset)
                )
                val outputIndex = Math.addExact(
                    range.outputSampleStart,
                    sampleOffset
                )
                require(historyIndex in historyRing.indices) {
                    "Native overlap history read falls outside the supplied ring."
                }
                require(outputIndex in 0 until frameSampleCount) {
                    "Native overlap output write falls outside the current frame."
                }
                outputFrame[outputIndex] =
                    historyRing[historyIndex] + outputFrame[outputIndex]
                addedSampleCount += 1
            }
        }

        // C740 applies the configured output window after all overlap adds.
        for (sampleIndex in 0 until frameSampleCount) {
            outputFrame[sampleIndex] =
                outputWindow[sampleIndex] * outputFrame[sampleIndex]
        }

        return S5MegpoidNativeOverlapAddResult(
            cursorAfterAppend = cursorAfterAppend,
            currentFrameWriteSlot = writeSlot,
            ranges = ranges,
            addedSampleCount = addedSampleCount
        )
    }
}

data class S5MegpoidNativeOverlapAddResult(
    val cursorAfterAppend: UInt,
    val currentFrameWriteSlot: UInt,
    val ranges: List<S5MegpoidNativeOverlapAddRange>,
    val addedSampleCount: Int
)
