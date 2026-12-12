package com.kmj.vea.engine

import com.kmj.vea.data.VeaClip
import com.kmj.vea.data.VeaNote
import com.kmj.vea.data.VeaProject
import com.kmj.vea.data.VeaTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class G2paJapaneseAiNasalProjectIntegrationTest {
    @Test
    fun aiVoiceBankWritesAsciiBackslashNasalThroughToProjectNote() {
        val initialSnapshot = G2paNoteSnapshot(
            lyric = "ん",
            phonemes = "",
            phonemeWriteBlocked = false,
            phonemesValid = false,
            languageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )

        // The active VoiceBank major version is the source of the native
        // Japanese manager's fixed-vs-contextual nasal mode decision.
        val tailPlan = G2paJapaneseNasalTailUpdatePlanner.plan(
            cursorNotes = listOf(initialSnapshot),
            range = G2paJapaneseNasalTailRange(
                startInclusive = 0,
                endExclusive = 1
            ),
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID,
            voiceBankId = "megpoid-v7",
            versionProvider = G2paJapaneseVoiceBankVersionProvider { 7 }
        )

        val update = tailPlan.updates.single()
        assertEquals("N\\", update.phonemes)
        assertEquals(0x005C, update.phonemes[1].code)

        val batch = G2paJapaneseNoteWriteBatch(
            partId = "part-jpn",
            positionTick = 1920L,
            candidateIndex = 0,
            languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
            nextCursorNoteId = null,
            segmentWrites = emptyList(),
            nasalTailWrites = listOf(
                G2paJapaneseNoteWriteRequest(
                    noteId = "note-nasal",
                    stage = G2paJapaneseNoteWriteRequest.Stage.NASAL_TAIL,
                    phonemeWrite = G2paJapanesePhonemeWriteRequest(
                        phonemes = update.phonemes,
                        phonemesValid = update.phonemesValid,
                        languageId = update.languageId,
                        nativeOptionFlags = update.nativeOptionFlags,
                        nativeMode = update.nativeMode
                    )
                )
            )
        )

        val store = G2paJapaneseNoteStateStore(
            listOf(
                G2paJapaneseOwnedNoteState(
                    noteId = "note-nasal",
                    partId = "part-jpn",
                    positionTick = 1920L,
                    snapshot = initialSnapshot
                )
            )
        )
        val project = VeaProject(
            name = "Japanese nasal test",
            tracks = listOf(
                VeaTrack(
                    name = "Vocal",
                    clips = listOf(
                        VeaClip(
                            id = "clip-jpn",
                            name = "Japanese Part",
                            startBar = 1,
                            lengthBars = 4,
                            notes = listOf(
                                VeaNote(
                                    id = "note-nasal",
                                    startTick = 1920,
                                    lyric = "ん",
                                    phoneme = ""
                                )
                            )
                        )
                    )
                )
            )
        )

        val committed = store.applyToProject(batch, project)
        val written = committed.project.tracks
            .single().clips.single().notes.single().phoneme

        assertEquals("N\\", written)
        assertEquals(0x005C, written[1].code)
        assertTrue(committed.application.allWritesSucceeded)
        assertEquals(
            G2paJapaneseNoteWriteResultOrigin.LOCAL_STATE_APPLICATION,
            committed.application.writeResults.single().origin
        )
        assertEquals(
            "N\\",
            store.get("note-nasal")?.snapshot?.phonemes
        )
    }
}
