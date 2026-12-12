package com.kmj.vea.engine

import com.kmj.vea.data.VeaClip
import com.kmj.vea.data.VeaNote
import com.kmj.vea.data.VeaProject
import com.kmj.vea.data.VeaTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class G2paJapaneseNoteProjectAdapterTest {
    @Test
    fun appliesOwnedNoteTextBackToMatchingProjectNotes() {
        val application = applicationForTarget()
        val original = projectWithNotes(
            VeaNote(
                id = "note-1",
                startTick = 960,
                pitch = 62,
                lyric = "ん",
                phoneme = "old"
            ),
            VeaNote(
                id = "note-2",
                startTick = 1440,
                pitch = 64,
                lyric = "き",
                phoneme = "ki"
            )
        )

        val updated = G2paJapaneseNoteProjectAdapter.applyTextResult(
            project = original,
            application = application
        )
        val notes = updated.tracks.single().clips.single().notes

        assertEquals("ン", notes[0].lyric)
        assertEquals("N", notes[0].phoneme)
        assertEquals(960, notes[0].startTick)
        assertEquals(62, notes[0].pitch)
        assertEquals("き", notes[1].lyric)
        assertEquals("ki", notes[1].phoneme)
        assertEquals("ん", original.tracks.single().clips.single().notes[0].lyric)
    }

    @Test
    fun rejectsWhenAnUpdatedNoteIsMissingFromTheProject() {
        val project = projectWithNotes(
            VeaNote(
                id = "other-note",
                startTick = 960,
                lyric = "あ"
            )
        )

        assertThrows(IllegalArgumentException::class.java) {
            G2paJapaneseNoteProjectAdapter.applyTextResult(
                project = project,
                application = applicationForTarget()
            )
        }
    }

    @Test
    fun rejectsDuplicateTargetNoteIdsAcrossClips() {
        val duplicate = VeaNote(id = "note-1", startTick = 960)
        val project = VeaProject(
            name = "Test",
            tracks = listOf(
                VeaTrack(
                    name = "Vocal",
                    clips = listOf(
                        VeaClip(
                            id = "clip-a",
                            name = "A",
                            startBar = 1,
                            lengthBars = 4,
                            notes = listOf(duplicate)
                        ),
                        VeaClip(
                            id = "clip-b",
                            name = "B",
                            startBar = 5,
                            lengthBars = 4,
                            notes = listOf(duplicate.copy(startTick = 1920))
                        )
                    )
                )
            )
        )

        assertThrows(IllegalArgumentException::class.java) {
            G2paJapaneseNoteProjectAdapter.applyTextResult(
                project = project,
                application = applicationForTarget()
            )
        }
    }

    private fun applicationForTarget(): G2paJapaneseNoteWriteApplication {
        val state = G2paJapaneseOwnedNoteState(
            noteId = "note-1",
            partId = "part-1",
            positionTick = 960L,
            snapshot = G2paNoteSnapshot(
                lyric = "ン",
                phonemes = "N",
                phonemeWriteBlocked = false,
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID
            )
        )
        val request = G2paJapaneseNoteWriteRequest(
            noteId = "note-1",
            stage = G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
            lyricWrite = G2paJapaneseLyricWriteRequest(
                lyric = "ン",
                nativeOptionFlags = 0x0F
            ),
            phonemeWrite = G2paJapanesePhonemeWriteRequest(
                phonemes = "N",
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
                nativeOptionFlags = 0x0F,
                nativeMode = 0x26
            )
        )
        val batch = G2paJapaneseNoteWriteBatch(
            partId = "part-1",
            positionTick = 960L,
            candidateIndex = 0,
            languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
            nextCursorNoteId = null,
            segmentWrites = listOf(request),
            nasalTailWrites = emptyList()
        )
        return G2paJapaneseNoteWriteApplier.apply(
            batch = batch,
            currentNotesById = mapOf(state.noteId to state)
        )
    }

    private fun projectWithNotes(vararg notes: VeaNote) = VeaProject(
        name = "Test",
        tracks = listOf(
            VeaTrack(
                name = "Vocal",
                clips = listOf(
                    VeaClip(
                        id = "clip-1",
                        name = "Clip",
                        startBar = 1,
                        lengthBars = 4,
                        notes = notes.toList()
                    )
                )
            )
        )
    )
}
