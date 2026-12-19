package com.kmj.vea.engine

/**
 * Computes the exact source/output spans used by FUN_18012C740's overlap-add
 * loop. This does not own or allocate the native +0x78 history ring.
 */
object S5MegpoidNativeOverlapAddRangePlanner {
    fun buildPlans(
        frameSampleCount: Int,
        overlapHalfLimit: Int,
        fftSize: Int,
        alignmentOffset: Int,
        overlapFrameCount: Int,
        writeCursorAfterAppend: UInt,
        historyFrameMask: UInt
    ): List<S5MegpoidNativeOverlapAddRange> {
        require(frameSampleCount >= 0) {
            "Native output frame sample count cannot be negative."
        }
        require(overlapHalfLimit >= 0) {
            "Native overlap half-limit cannot be negative."
        }
        require(fftSize > 0) {
            "Native overlap FFT size must be positive."
        }
        require(overlapFrameCount >= 0) {
            "Native overlap frame count cannot be negative."
        }
        require(historyFrameMask != UInt.MAX_VALUE &&
            ((historyFrameMask + 1u) and historyFrameMask) == 0u
        ) {
            "Native overlap history mask must be capacity - 1 for a power-of-two ring."
        }

        val fftHalf = fftSize / 2
        val plans = ArrayList<S5MegpoidNativeOverlapAddRange>()

        for (overlapIndex in 0 until overlapFrameCount) {
            val alignmentDelta = alignmentOffset - overlapIndex

            var sourceStart = minOf(
                overlapHalfLimit,
                -(alignmentDelta * frameSampleCount)
            ) + fftHalf
            if (sourceStart < 0) sourceStart = 0

            var sourceEnd = minOf(
                overlapHalfLimit,
                (1 - alignmentDelta) * frameSampleCount
            ) + fftHalf
            if (sourceEnd < 0) sourceEnd = 0

            val outputStart = if (sourceEnd <= frameSampleCount) {
                frameSampleCount - sourceEnd
            } else {
                0
            }
            val sampleCount = sourceEnd - sourceStart
            if (sampleCount <= 0) continue

            val frameSlot = (
                writeCursorAfterAppend - overlapIndex.toUInt() - 1u
                ) and historyFrameMask

            plans += S5MegpoidNativeOverlapAddRange(
                overlapIndex = overlapIndex,
                historyFrameSlot = frameSlot,
                historySampleStart = sourceStart - outputStart,
                outputSampleStart = outputStart,
                sampleCount = sampleCount
            )
        }

        return plans
    }
}

/** One positive-length history-to-output span from the native overlap-add loop. */
data class S5MegpoidNativeOverlapAddRange(
    val overlapIndex: Int,
    val historyFrameSlot: UInt,
    val historySampleStart: Int,
    val outputSampleStart: Int,
    val sampleCount: Int
)
