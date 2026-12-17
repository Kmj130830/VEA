package com.kmj.vea.engine

import kotlin.math.ceil
import kotlin.math.floor

/**
 * VSM's DirectPitches tick-to-render-frame coordinate conversion.
 *
 * FUN_180147F00 / FUN_180148610 use:
 * 1. secondsBetween(frameOriginTick, frameOriginTick + notePositionTick + pointTick),
 * 2. a 0.5-second render lead-in,
 * 3. floor(seconds * 44100 + 0.5) sample rounding,
 * 4. llround(samplePosition / 256) frame rounding.
 *
 * The helper keeps the two rounding stages separate because collapsing them
 * into a single tick-to-frame scale can change boundary frames.
 */
object VsmNoteDirectPitchFrameIndexBuilder {
    const val SAMPLE_RATE = 44_100
    const val FRAME_SAMPLE_COUNT = 256
    const val RENDER_LEAD_IN_SECONDS = 0.5

    fun frameIndexForNoteTick(
        tempoMap: VsmTempoMap,
        frameOriginTick: Long,
        notePositionTick: Long,
        directPitchTickOffset: Int
    ): Long {
        val noteAbsoluteTick = Math.addExact(frameOriginTick, notePositionTick)
        val targetTick = Math.addExact(noteAbsoluteTick, directPitchTickOffset.toLong())
        val elapsedSeconds = tempoMap.secondsBetween(frameOriginTick, targetTick)
        val sampleCoordinate = (
            (elapsedSeconds + RENDER_LEAD_IN_SECONDS) * SAMPLE_RATE.toDouble() + 0.5
            )
        require(sampleCoordinate.isFinite()) {
            "DirectPitches sample coordinate must be finite."
        }

        val roundedSamplePosition = floor(sampleCoordinate)
        require(
            roundedSamplePosition >= Long.MIN_VALUE.toDouble() &&
                roundedSamplePosition < Long.MAX_VALUE.toDouble()
        ) {
            "DirectPitches sample coordinate exceeds the signed 64-bit range."
        }
        val sampleIndex = roundedSamplePosition.toLong()
        val frameCoordinate = sampleIndex.toDouble() / FRAME_SAMPLE_COUNT.toDouble()
        return roundHalfAwayFromZero(frameCoordinate)
    }

    private fun roundHalfAwayFromZero(value: Double): Long {
        require(value.isFinite()) {
            "DirectPitches frame coordinate must be finite."
        }
        val rounded = if (value < 0.0) {
            ceil(value - 0.5)
        } else {
            floor(value + 0.5)
        }
        require(
            rounded >= Long.MIN_VALUE.toDouble() &&
                rounded < Long.MAX_VALUE.toDouble()
        ) {
            "DirectPitches frame index exceeds the signed 64-bit range."
        }
        return rounded.toLong()
    }
}
