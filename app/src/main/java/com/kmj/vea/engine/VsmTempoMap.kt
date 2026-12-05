package com.kmj.vea.engine

import kotlin.math.floor

/**
 * One VSM tempo-change entry.
 *
 * The native VSM time integrator reads an 8-byte pair: the change tick
 * followed by an integer tempo value scaled by 100.
 */
data class VsmTempoChange(
    val tick: Int,
    val tempoHundredthsBpm: Int
) {
    init {
        require(tempoHundredthsBpm > 0) {
            "Tempo must be a positive hundredths-of-BPM value."
        }
    }
}

/**
 * Portable representation of the VSM tempo-event map.
 *
 * VSM's recovered conversion uses 480 ticks per quarter note and interprets
 * the stored tempo integer as BPM * 100. When no tempo event is active yet,
 * the native function uses 12000 (120.00 BPM).
 *
 * This is a pure timebase value object. It is not connected to project
 * serialization or VsmMidiInputScheduler in this step.
 */
data class VsmTempoMap(
    val changes: List<VsmTempoChange> = emptyList(),
    val defaultTempoHundredthsBpm: Int = DEFAULT_TEMPO_HUNDREDTHS_BPM
) {
    init {
        require(defaultTempoHundredthsBpm > 0) {
            "Default tempo must be a positive hundredths-of-BPM value."
        }
        require(changes.zipWithNext().all { (left, right) -> left.tick < right.tick }) {
            "Tempo changes must be strictly ordered by tick with no duplicate positions."
        }
    }

    /**
     * Returns elapsed seconds between two sequence ticks using piecewise
     * tempo integration. Reversed ranges return a negative duration, matching
     * VSM's sign-preserving interval conversion.
     *
     * The native function accepts signed 32-bit tick coordinates.
     */
    fun secondsBetween(startTick: Long, endTick: Long): Double {
        require(startTick in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
            "Start tick is outside the native signed 32-bit range."
        }
        require(endTick in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
            "End tick is outside the native signed 32-bit range."
        }
        if (startTick == endTick) return 0.0

        val forward = endTick > startTick
        val firstTick = minOf(startTick, endTick)
        val lastTick = maxOf(startTick, endTick)

        var activeIndex = lastChangeAtOrBefore(firstTick)
        var activeTempo = changes.getOrNull(activeIndex)?.tempoHundredthsBpm
            ?: defaultTempoHundredthsBpm
        var nextIndex = activeIndex + 1
        var cursorTick = firstTick
        var accumulatedSeconds = 0.0

        while (cursorTick < lastTick) {
            val nextChangeTick = changes.getOrNull(nextIndex)?.tick?.toLong()
            val segmentEnd = if (nextChangeTick != null && nextChangeTick < lastTick) {
                nextChangeTick
            } else {
                lastTick
            }

            val segmentTicks = segmentEnd - cursorTick
            if (segmentTicks > 0L) {
                val bpm = activeTempo.toDouble() / TEMPO_SCALE.toDouble()
                val segmentSeconds = (segmentTicks.toDouble() / TICKS_PER_QUARTER.toDouble()) *
                    (SECONDS_PER_MINUTE / bpm)
                accumulatedSeconds += segmentSeconds
            }

            cursorTick = segmentEnd
            if (cursorTick < lastTick && nextChangeTick == cursorTick) {
                activeIndex = nextIndex
                activeTempo = changes[activeIndex].tempoHundredthsBpm
                nextIndex = activeIndex + 1
            }
        }

        return if (forward) accumulatedSeconds else -accumulatedSeconds
    }

    /** Returns elapsed seconds from sequence tick zero to [tick]. */
    fun secondsAt(tick: Long): Double = secondsBetween(0L, tick)

    /**
     * Converts an absolute sequence tick to a sample index using the
     * piecewise tempo map and the VSM-observed nearest-sample rule:
     * floor(seconds * sampleRate + 0.5).
     *
     * The signed result is intentional because [secondsAt] supports the
     * native signed 32-bit tick domain. Render schedulers may impose a
     * non-negative timeline constraint at their own boundary.
     */
    fun sampleAt(tick: Long, sampleRate: Int = DEFAULT_SAMPLE_RATE): Long {
        require(sampleRate in 8_000..192_000) {
            "Sample rate must be between 8000 and 192000 Hz."
        }
        val unrounded = secondsAt(tick) * sampleRate.toDouble()
        require(unrounded.isFinite()) {
            "Tick position exceeds the supported audio timeline."
        }
        val rounded = floor(unrounded + 0.5)
        require(
            rounded.isFinite() &&
                rounded >= Long.MIN_VALUE.toDouble() &&
                rounded < Long.MAX_VALUE.toDouble()
        ) {
            "Sample position exceeds the supported signed 64-bit range."
        }
        return rounded.toLong()
    }

    private fun lastChangeAtOrBefore(tick: Long): Int {
        var low = 0
        var high = changes.lastIndex
        var result = -1

        while (low <= high) {
            val middle = low + (high - low) / 2
            if (changes[middle].tick.toLong() <= tick) {
                result = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return result
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE: Int = 44_100
        const val TICKS_PER_QUARTER: Int = 480
        const val TEMPO_SCALE: Int = 100
        const val DEFAULT_TEMPO_HUNDREDTHS_BPM: Int = 12_000
        private const val SECONDS_PER_MINUTE: Double = 60.0
    }
}
