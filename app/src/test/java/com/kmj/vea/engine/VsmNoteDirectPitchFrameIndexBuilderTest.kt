package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class VsmNoteDirectPitchFrameIndexBuilderTest {
    @Test
    fun mapsHalfSecondLeadInAndNative256SampleFrameRounding() {
        val tempo = VsmTempoMap()

        assertEquals(
            86L,
            VsmNoteDirectPitchFrameIndexBuilder.frameIndexForNoteTick(
                tempoMap = tempo,
                frameOriginTick = 0,
                notePositionTick = 0,
                directPitchTickOffset = 0
            )
        )
        assertEquals(
            258L,
            VsmNoteDirectPitchFrameIndexBuilder.frameIndexForNoteTick(
                tempoMap = tempo,
                frameOriginTick = 0,
                notePositionTick = 480,
                directPitchTickOffset = 0
            )
        )
    }

    @Test
    fun usesPiecewiseTempoMapBeforeSampleAndFrameRounding() {
        val tempo = VsmTempoMap(
            changes = listOf(VsmTempoChange(tick = 480, tempoHundredthsBpm = 6_000))
        )

        assertEquals(
            431L,
            VsmNoteDirectPitchFrameIndexBuilder.frameIndexForNoteTick(
                tempoMap = tempo,
                frameOriginTick = 0,
                notePositionTick = 960,
                directPitchTickOffset = 0
            )
        )
    }

    @Test
    fun preservesNegativeTimeRoundingBeforeRenderLeadIn() {
        assertEquals(
            -86L,
            VsmNoteDirectPitchFrameIndexBuilder.frameIndexForNoteTick(
                tempoMap = VsmTempoMap(),
                frameOriginTick = 0,
                notePositionTick = 0,
                directPitchTickOffset = -480
            )
        )
    }

    @Test
    fun honorsNonZeroFrameOriginAndNoteRelativeDirectPitchOffset() {
        val actual = VsmNoteDirectPitchFrameIndexBuilder.frameIndexForNoteTick(
            tempoMap = VsmTempoMap(),
            frameOriginTick = 240,
            notePositionTick = 240,
            directPitchTickOffset = 240
        )

        assertEquals(258L, actual)
    }
}
