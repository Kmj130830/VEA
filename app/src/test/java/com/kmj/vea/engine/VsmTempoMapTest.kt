package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class VsmTempoMapTest {
    @Test
    fun defaultTempoConvertsOneQuarterNoteToHalfSecond() {
        val map = VsmTempoMap()

        assertEquals(0.5, map.secondsBetween(0L, 480L), 1e-12)
        assertEquals(1.0, map.secondsBetween(0L, 960L), 1e-12)
    }

    @Test
    fun tempoChangesAreIntegratedPiecewise() {
        val map = VsmTempoMap(
            changes = listOf(
                VsmTempoChange(tick = 480, tempoHundredthsBpm = 6_000)
            )
        )

        // First quarter at 120 BPM = 0.5 s; second at 60 BPM = 1.0 s.
        assertEquals(1.5, map.secondsBetween(0L, 960L), 1e-12)
    }

    @Test
    fun latestTempoChangeBeforeStartIsUsed() {
        val map = VsmTempoMap(
            changes = listOf(
                VsmTempoChange(tick = 480, tempoHundredthsBpm = 6_000),
                VsmTempoChange(tick = 1_440, tempoHundredthsBpm = 18_000)
            )
        )

        assertEquals(1.0, map.secondsBetween(960L, 1_440L), 1e-12)
    }

    @Test
    fun tempoChangeAtStartTickAppliesToTheWholeFollowingSegment() {
        val map = VsmTempoMap(
            changes = listOf(
                VsmTempoChange(tick = 480, tempoHundredthsBpm = 6_000)
            )
        )

        assertEquals(1.0, map.secondsBetween(480L, 960L), 1e-12)
    }

    @Test
    fun reversedRangeReturnsNegativeElapsedTime() {
        val map = VsmTempoMap(
            changes = listOf(
                VsmTempoChange(tick = 480, tempoHundredthsBpm = 6_000)
            )
        )

        assertEquals(-1.5, map.secondsBetween(960L, 0L), 1e-12)
        assertEquals(0.0, map.secondsBetween(960L, 960L), 0.0)
    }

    @Test
    fun secondsAtUsesTickZeroAsTheSequenceOrigin() {
        val map = VsmTempoMap(
            changes = listOf(
                VsmTempoChange(tick = 480, tempoHundredthsBpm = 6_000)
            )
        )

        assertEquals(0.5, map.secondsAt(480L), 1e-12)
        assertEquals(1.5, map.secondsAt(960L), 1e-12)
    }

    @Test
    fun sampleAtUsesNearestSampleRoundingAtDefaultTempo() {
        val map = VsmTempoMap()

        assertEquals(22_050L, map.sampleAt(480L, 44_100))
        assertEquals(44_100L, map.sampleAt(960L, 44_100))
    }

    @Test
    fun sampleAtIntegratesTempoChangesBeforeRounding() {
        val map = VsmTempoMap(
            changes = listOf(
                VsmTempoChange(tick = 480, tempoHundredthsBpm = 6_000)
            )
        )

        // 480 ticks at 120 BPM = 0.5 s; 96 more ticks at 60 BPM = 0.2 s.
        assertEquals(30_870L, map.sampleAt(576L, 44_100))
    }

    @Test
    fun sampleAtPreservesSignedTickConversion() {
        val map = VsmTempoMap()

        assertEquals(-22_050L, map.sampleAt(-480L, 44_100))
    }

    @Test(expected = IllegalArgumentException::class)
    fun sampleAtRejectsUnsupportedSampleRate() {
        VsmTempoMap().sampleAt(480L, 7_999)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnorderedTempoChanges() {
        VsmTempoMap(
            changes = listOf(
                VsmTempoChange(tick = 960, tempoHundredthsBpm = 12_000),
                VsmTempoChange(tick = 480, tempoHundredthsBpm = 6_000)
            )
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateTempoChangeTicks() {
        VsmTempoMap(
            changes = listOf(
                VsmTempoChange(tick = 480, tempoHundredthsBpm = 12_000),
                VsmTempoChange(tick = 480, tempoHundredthsBpm = 6_000)
            )
        )
    }
}
