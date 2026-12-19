package com.kmj.vea.engine

/**
 * Builds the integer stage/offset schedule written by FUN_180082220.
 *
 * The companion Float coefficient buffer is intentionally not built here.
 * The native routine fills that buffer with a separate, recursive
 * sine/cosine layout whose complete indexing contract is still under study.
 */
object S5MegpoidNativeFftStageScheduleBuilder {
    fun buildIntegerSchedule(fftSize: Int): IntArray {
        require(fftSize > 0) {
            "Native FFT schedule requires a positive FFT size."
        }

        val quarterSize = fftSize ushr 2
        val geometry = S5MegpoidNativeFftPlanDescriptorLayout.forFftSize(fftSize)
        val schedule = IntArray(geometry.scheduleElementCount)

        // FUN_180082220 starts by setting these two metadata fields.
        schedule[0] = quarterSize
        schedule[1] = 1

        if (quarterSize < 3) {
            return schedule
        }

        val halfQuarterSize = quarterSize ushr 1
        if (halfQuarterSize == 4) {
            // Native special path for the quarter-size eight case.
            return schedule
        }

        if (halfQuarterSize > 4) {
            schedule[2] = 0
            schedule[3] = 0x10

            var remainingQuarterSize = quarterSize
            var stageSpan = 2
            while (remainingQuarterSize > 0x20) {
                val sourceEnd = stageSpan * 2
                for (sourceIndex in stageSpan until sourceEnd) {
                    val value = schedule[sourceIndex]
                    schedule[stageSpan + sourceIndex] = value * 4
                    schedule[(stageSpan * 2) + sourceIndex] =
                        value * 4 + stageSpan * 0x10
                }
                remainingQuarterSize = remainingQuarterSize ushr 2
                stageSpan *= 2
            }
        }

        return schedule
    }
}
