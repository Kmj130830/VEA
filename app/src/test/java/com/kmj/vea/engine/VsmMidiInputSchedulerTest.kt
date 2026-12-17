package com.kmj.vea.engine

import com.kmj.vea.data.PitchPoint
import com.kmj.vea.data.VeaClip
import com.kmj.vea.data.VeaNote
import com.kmj.vea.data.VeaProject
import com.kmj.vea.data.VeaTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VsmMidiInputSchedulerTest {
    @Test
    fun convertsOneQuarterNoteAt120BpmTo22050Samples() {
        val track = VeaTrack(
            id = "vocal-1",
            name = "Vocal",
            clips = listOf(
                VeaClip(
                    id = "clip-1",
                    name = "Verse",
                    startBar = 1,
                    lengthBars = 1,
                    notes = listOf(
                        VeaNote(
                            id = "note-1",
                            startTick = 0,
                            lengthTick = 480,
                            pitch = 60,
                            lyric = "あ",
                            phoneme = "a"
                        )
                    )
                )
            )
        )

        val schedule = VsmMidiInputScheduler.schedule(VeaProject(bpm = 120), track)

        assertEquals(22_050L, schedule.totalSampleCount)
        assertEquals(87, schedule.chunks.size)
        assertEquals(256, schedule.chunks.first().renderSampleCount)
        assertEquals(256, schedule.chunks.first().validSampleCount)
        assertEquals(34, schedule.chunks.last().validSampleCount)

        val event = schedule.chunks.first().noteStarts.single()
        assertEquals(0L, event.absoluteStartTick)
        assertEquals(480L, event.durationTicks)
        assertEquals(0L, event.absoluteStartSample)
        assertEquals(0, event.frameOffsetInChunk)
        assertEquals(22_050L, event.durationSamples)
        assertEquals(44_100, event.sampleRate)
        assertEquals(0.0, event.interval.startSeconds, 1e-9)
        assertEquals(0.5, event.interval.endSeconds, 1e-9)
        assertEquals(0.5, event.interval.durationSeconds, 1e-9)
        assertEquals("あ", event.lyric)
        assertEquals("a", event.phoneme)
        assertEquals(listOf("あ"), event.lyricTokens)
    }

    @Test
    fun offsetsClipBarsAndSplitsNoteStartAcross256SampleChunks() {
        val track = VeaTrack(
            id = "vocal-2",
            name = "Vocal",
            clips = listOf(
                VeaClip(
                    id = "clip-2",
                    name = "Second bar",
                    startBar = 2,
                    lengthBars = 1,
                    notes = listOf(
                        VeaNote(
                            id = "note-2",
                            startTick = 0,
                            lengthTick = 480,
                            pitch = 64
                        )
                    )
                )
            )
        )

        val schedule = VsmMidiInputScheduler.schedule(VeaProject(bpm = 120), track)
        val noteChunk = schedule.chunks.first { it.noteStarts.isNotEmpty() }
        val event = noteChunk.noteStarts.single()

        assertEquals(1_920L, event.absoluteStartTick)
        assertEquals(480L, event.durationTicks)
        assertEquals(88_200L, event.absoluteStartSample)
        assertEquals(2.0, event.interval.startSeconds, 1e-9)
        assertEquals(2.5, event.interval.endSeconds, 1e-9)
        assertEquals(344, noteChunk.index)
        assertEquals(136, event.frameOffsetInChunk)
        assertEquals(110_250L, schedule.totalSampleCount)
        assertEquals(431, schedule.chunks.size)
        assertEquals(170, schedule.chunks.last().validSampleCount)
    }

    @Test
    fun keepsSameSampleEventsInStableSourceOrder() {
        val first = VeaNote(id = "first", startTick = 0, lengthTick = 480, pitch = 60)
        val second = VeaNote(id = "second", startTick = 0, lengthTick = 240, pitch = 62)
        val track = VeaTrack(
            id = "vocal-3",
            name = "Vocal",
            clips = listOf(
                VeaClip(
                    id = "clip-3",
                    name = "Same start",
                    startBar = 1,
                    lengthBars = 1,
                    notes = listOf(first, second)
                )
            )
        )

        val schedule = VsmMidiInputScheduler.schedule(VeaProject(bpm = 120), track)
        val events = schedule.chunks.first().noteStarts

        assertEquals(listOf("first", "second"), events.map { it.noteId })
        assertTrue(events.all { it.frameOffsetInChunk == 0 })
    }


    @Test
    fun preservesNoteRelativePitchPointsOnTheRoundedAbsoluteSampleTimeline() {
        val note = VeaNote(
            id = "bent-note",
            startTick = 480,
            lengthTick = 480,
            pitch = 69,
            pitchPoints = listOf(
                PitchPoint(480, -10),
                PitchPoint(0, -25),
                PitchPoint(240, 45)
            )
        )
        val track = VeaTrack(
            id = "pitch-track",
            name = "Pitch",
            clips = listOf(
                VeaClip(
                    id = "pitch-clip",
                    name = "Pitch curve",
                    startBar = 1,
                    lengthBars = 1,
                    notes = listOf(note)
                )
            )
        )

        val schedule = VsmMidiInputScheduler.schedule(VeaProject(bpm = 120), track)
        val scheduled = schedule.chunks.flatMap { it.noteStarts }.single()

        assertEquals(listOf(0, 240, 480), scheduled.pitchPoints.map { it.tick })
        assertEquals(
            listOf(22_050L, 33_075L, 44_100L),
            scheduled.pitchPoints.map { it.absoluteSample }
        )
        assertEquals(listOf(-25, 45, -10), scheduled.pitchPoints.map { it.cents })
        val directPitchSnapshot = scheduled.directPitchCurveSnapshot()
        assertEquals(3, directPitchSnapshot.pointCount)
        assertEquals(0, directPitchSnapshot.pointAt(0).tickOffset)
        assertEquals(-25f, directPitchSnapshot.pointAt(0).valueFloat32, 0f)
        assertEquals(240, directPitchSnapshot.pointAt(1).tickOffset)
        assertEquals(45f, directPitchSnapshot.pointAt(1).valueFloat32, 0f)
        assertEquals(480, directPitchSnapshot.pointAt(2).tickOffset)
        assertEquals(-10f, directPitchSnapshot.pointAt(2).valueFloat32, 0f)
    }

    @Test
    fun emptyTrackProducesNoRenderChunks() {
        val schedule = VsmMidiInputScheduler.schedule(
            VeaProject(),
            VeaTrack(name = "Empty")
        )

        assertEquals(0L, schedule.totalSampleCount)
        assertTrue(schedule.chunks.isEmpty())
    }
}
