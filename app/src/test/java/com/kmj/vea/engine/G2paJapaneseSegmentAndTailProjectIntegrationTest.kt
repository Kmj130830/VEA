package com.kmj.vea.engine

import com.kmj.vea.data.VeaClip
import com.kmj.vea.data.VeaNote
import com.kmj.vea.data.VeaProject
import com.kmj.vea.data.VeaTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class G2paJapaneseSegmentAndTailProjectIntegrationTest {
    @Test
    fun appliesSelectedJapaneseSegmentThenUpdatesPreviousNasalNoteInProject() {
        val partId = "jpn-part"
        val positionTick = 960L
        val previousNasalId = "note-nasal"
        val segmentNoteId = "note-segment"
        // Recovered from the JPN manager language-ID getter.
        val languageIdFixture = G2paJapaneseManagerContract.LANGUAGE_ID

        val initialSnapshots = mapOf(
            previousNasalId to G2paNoteSnapshot(
                lyric = "ん",
                phonemes = "",
                phonemeWriteBlocked = false,
                phonemesValid = false,
                languageId = languageIdFixture
            ),
            segmentNoteId to G2paNoteSnapshot(
                lyric = "き",
                phonemes = "old",
                phonemeWriteBlocked = false,
                phonemesValid = false,
                languageId = languageIdFixture
            )
        )

        val cursorChain = G2paNoteCursorChain(
            partId = partId,
            positionTick = positionTick,
            nodes = listOf(
                G2paNoteCursorNode(
                    partId = partId,
                    noteId = previousNasalId,
                    partNoteIndex = 0,
                    positionTick = positionTick,
                    snapshot = initialSnapshots.getValue(previousNasalId)
                ),
                G2paNoteCursorNode(
                    partId = partId,
                    noteId = segmentNoteId,
                    partNoteIndex = 1,
                    positionTick = positionTick,
                    snapshot = initialSnapshots.getValue(segmentNoteId)
                )
            )
        )

        val track = VeaTrack(
            name = "Japanese vocal",
            language = "jpn",
            singerId = "ai_megpoid_v7",
            clips = listOf(
                VeaClip(
                    id = "jpn-clip",
                    name = "Part",
                    startBar = 1,
                    lengthBars = 4,
                    notes = listOf(
                        VeaNote(
                            id = previousNasalId,
                            startTick = 480,
                            lyric = "ん",
                            phoneme = ""
                        ),
                        VeaNote(
                            id = segmentNoteId,
                            startTick = 960,
                            lyric = "き",
                            phoneme = "old"
                        )
                    )
                )
            )
        )
        val project = VeaProject(
            name = "Japanese G2PA integration",
            tracks = listOf(track)
        )

        val candidates = G2paCandidateSyllableArray(
            candidates = listOf(
                G2paSyllableSegCandidate(
                    languageId = languageIdFixture,
                    syllableSegArray = G2paSyllableSegArray(
                        segments = listOf(G2paSyllableSegment("あ", "a"))
                    )
                )
            )
        )

        // The native segment setters have already changed the target Note
        // when the Japanese manager runs its post-segment nasal-tail pass.
        val postSegmentSnapshots = initialSnapshots + (
            segmentNoteId to G2paNoteSnapshot(
                lyric = "あ",
                phonemes = "a",
                phonemeWriteBlocked = false,
                phonemesValid = true,
                languageId = languageIdFixture
            )
        )

        val adapter = VocaloidAiEngineAdapter(
            g2paVersionProvider = G2paJapaneseVoiceBankVersionProvider { 7 }
        )
        val batch = adapter.planJapaneseNoteWriteRequests(
            track = track,
            cursorChain = cursorChain,
            startNoteId = segmentNoteId,
            candidates = candidates,
            candidateIndex = 0,
            postSegmentSnapshotsByNoteId = postSegmentSnapshots,
            managerLanguageId = languageIdFixture
        )

        assertEquals(0, batch.candidateIndex)
        assertEquals(languageIdFixture, batch.languageId)
        assertEquals(listOf(segmentNoteId), batch.segmentWrites.map { it.noteId })
        assertEquals(listOf(previousNasalId), batch.nasalTailWrites.map { it.noteId })
        assertEquals(
            listOf(
                G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
                G2paJapaneseNoteWriteRequest.Stage.NASAL_TAIL
            ),
            batch.orderedWrites.map { it.stage }.distinct()
        )
        assertEquals("あ", batch.segmentWrites.single().lyricWrite?.lyric)
        assertEquals("a", batch.segmentWrites.single().phonemeWrite?.phonemes)
        assertEquals("N\\", batch.nasalTailWrites.single().phonemeWrite?.phonemes)
        assertEquals(
            0x005C,
            batch.nasalTailWrites.single().phonemeWrite!!.phonemes[1].code
        )

        val stateStore = G2paJapaneseNoteStateStore.fromCursorChain(cursorChain)
        val committed = adapter.applyJapaneseNoteWriteRequestsToProject(
            batch = batch,
            noteStateStore = stateStore,
            project = project
        )
        val writtenNotes = committed.project.tracks.single().clips.single().notes
        val nasalNote = writtenNotes.single { it.id == previousNasalId }
        val segmentNote = writtenNotes.single { it.id == segmentNoteId }

        assertEquals("ん", nasalNote.lyric)
        assertEquals("N\\", nasalNote.phoneme)
        assertEquals(0x005C, nasalNote.phoneme[1].code)
        assertEquals("あ", segmentNote.lyric)
        assertEquals("a", segmentNote.phoneme)
        assertTrue(committed.application.allWritesSucceeded)
        assertFalseNativeParity(committed.application)
        assertEquals("N\\", stateStore.get(previousNasalId)?.snapshot?.phonemes)
        assertEquals("a", stateStore.get(segmentNoteId)?.snapshot?.phonemes)
    }

    private fun assertFalseNativeParity(application: G2paJapaneseNoteWriteApplication) {
        // A successful Android-owned state transition is not a VSM native readback.
        assertTrue(!application.nativeParityVerified)
        assertTrue(application.writeResults.all {
            it.origin == G2paJapaneseNoteWriteResultOrigin.LOCAL_STATE_APPLICATION
        })
    }
}
