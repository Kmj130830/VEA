package com.kmj.vea.engine

import com.kmj.vea.data.VeaClip
import com.kmj.vea.data.VeaNote
import com.kmj.vea.data.VeaProject
import com.kmj.vea.data.VeaTrack
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VocaloidAiEngineAdapterG2paTest {
    @Test
    fun installedMegpoidManifestSelectsTheFixedAiNasalTailMode() {
        val engine = engineForVersion(major = 7)
        val plan = engine.planJapaneseNasalTailUpdates(
            track = megpoidTrack(),
            cursorNotes = cursorNotes(),
            range = tailRange(),
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )

        assertEquals(
            listOf(G2paJapaneseNasalTailUpdate(
                0,
                "N" + '\\',
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
                nativeOptionFlags = 0x0F,
                nativeMode = 0x26
            )),
            plan.updates
        )
    }

    @Test
    fun installedLegacyVoiceBankVersionSelectsContextualNextNoteMode() {
        val engine = engineForVersion(major = 5)
        val plan = engine.planJapaneseNasalTailUpdates(
            track = megpoidTrack(),
            cursorNotes = cursorNotes(),
            range = tailRange(),
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )

        assertEquals(
            listOf(G2paJapaneseNasalTailUpdate(
                0,
                "N'",
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
                nativeOptionFlags = 0x0F,
                nativeMode = 0x26
            )),
            plan.updates
        )
    }

    @Test
    fun boundPlannerResolvesContextualTailWriteToTheNativePartNoteId() {
        val engine = engineForVersion(major = 5)
        val chain = G2paNoteCursorChainBuilder.build(
            listOf(
                G2paNoteCursorNode(
                    partId = "native-part",
                    noteId = "nasal-note",
                    partNoteIndex = 4,
                    positionTick = 960,
                    snapshot = cursorNotes()[0]
                ),
                G2paNoteCursorNode(
                    partId = "native-part",
                    noteId = "following-note",
                    partNoteIndex = 9,
                    positionTick = 960,
                    snapshot = cursorNotes()[1]
                )
            )
        ).single()

        val plan = engine.planJapaneseNasalTailUpdates(
            track = megpoidTrack(),
            cursorChain = chain,
            startCursorIndex = 0,
            consumedNoteCount = 1,
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )

        assertEquals("native-part", plan.partId)
        assertEquals(960L, plan.positionTick)
        assertEquals(listOf("nasal-note"), plan.updates.map { it.noteId })
        assertEquals("N'", plan.updates.single().update.phonemes)
        assertEquals(0, plan.updates.single().update.cursorIndex)
    }

    @Test
    fun segmentApplicationStartsAtTheRequestedNoteAndReturnsFirstUnconsumedNote() {
        val engine = engineForVersion(major = 7)
        val chain = G2paNoteCursorChainBuilder.build(
            listOf(
                cursorNode("part-1", "note-a", 0, "あ"),
                cursorNode("part-1", "note-b", 1, "き"),
                cursorNode("part-1", "note-c", 2, "く")
            )
        ).single()

        val plan = engine.planJapaneseSyllableSegArrayApplication(
            track = megpoidTrack(),
            cursorChain = chain,
            startNoteId = "note-b",
            selectedSegments = G2paSyllableSegArray(
                listOf(
                    G2paSyllableSegment("き", "k i"),
                    G2paSyllableSegment("く", "k u")
                )
            ),
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )

        assertEquals("note-b", plan.startNoteId)
        assertEquals(listOf("note-b", "note-c"), plan.updates.map { it.noteId })
        assertEquals(1, plan.cursorAdvance.startCursorIndex)
        assertEquals(2, plan.cursorAdvance.consumedNoteCount)
        assertEquals(null, plan.nextCursorNoteId)
        assertEquals(0, plan.unprocessedSegmentCount)
        assertEquals(true, plan.requiresLanguageManagerTailProcessing)
    }

    @Test
    fun segmentApplicationReturnsTheNextNoteWhenTheChainIsNotConsumed() {
        val engine = engineForVersion(major = 7)
        val chain = G2paNoteCursorChainBuilder.build(
            listOf(
                cursorNode("part-1", "note-a", 0, "ん"),
                cursorNode("part-1", "note-b", 1, "き"),
                cursorNode("part-1", "note-c", 2, "く")
            )
        ).single()

        val plan = engine.planJapaneseSyllableSegArrayApplication(
            track = megpoidTrack(),
            cursorChain = chain,
            startNoteId = "note-a",
            selectedSegments = G2paSyllableSegArray(
                listOf(G2paSyllableSegment("ん", "N"))
            ),
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )

        assertEquals(listOf("note-a"), plan.updates.map { it.noteId })
        assertEquals("note-b", plan.nextCursorNoteId)
        assertEquals(0, plan.unprocessedSegmentCount)
    }

    @Test
    fun selectedCandidateIndexAndLanguageFlowIntoBoundSegmentPlan() {
        val engine = engineForVersion(major = 7)
        val chain = G2paNoteCursorChainBuilder.build(
            listOf(cursorNode("part-1", "note-1", 0, "ん"))
        ).single()
        val candidates = G2paCandidateSyllableArray(
            listOf(
                G2paSyllableSegCandidate(
                    languageId = 2,
                    syllableSegArray = G2paSyllableSegArray(
                        listOf(G2paSyllableSegment("가", "k a"))
                    )
                ),
                G2paSyllableSegCandidate(
                    languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
                    syllableSegArray = G2paSyllableSegArray(
                        listOf(G2paSyllableSegment("ん", "N"))
                    )
                )
            )
        )

        val plan = engine.planJapaneseSyllableSegArrayApplication(
            track = megpoidTrack(),
            cursorChain = chain,
            startNoteId = "note-1",
            candidate = candidates.select(1),
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )

        assertEquals(1, plan.selectedCandidateIndex)
        assertEquals(G2paJapaneseManagerContract.LANGUAGE_ID, plan.selectedCandidateLanguageId)
        assertEquals(listOf("note-1"), plan.updates.map { it.noteId })
        assertEquals("N", plan.updates.single().update.phonemes)
    }

    @Test
    fun selectedCandidateCannotBeAppliedThroughAnotherLanguageManager() {
        val engine = engineForVersion(major = 7)
        val chain = G2paNoteCursorChainBuilder.build(
            listOf(cursorNode("part-1", "note-1", 0, "ん"))
        ).single()
        val candidate = G2paSelectedSyllableSegCandidate(
            candidateIndex = 3,
            languageId = 2,
            syllableSegArray = G2paSyllableSegArray(
                listOf(G2paSyllableSegment("ん", "N"))
            )
        )

        assertThrows(IllegalArgumentException::class.java) {
            engine.planJapaneseSyllableSegArrayApplication(
                track = megpoidTrack(),
                cursorChain = chain,
                startNoteId = "note-1",
                candidate = candidate,
                managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
            )
        }
    }

    @Test
    fun nasalTailPlannerUsesPostSegmentNoteStateAndKeepsStableIds() {
        val engine = engineForVersion(major = 5)
        val chain = G2paNoteCursorChainBuilder.build(
            listOf(
                cursorNode("part-1", "nasal-note", 0, "ん"),
                cursorNode("part-1", "following-note", 1, "き")
            )
        ).single()
        val segmentPlan = engine.planJapaneseSyllableSegArrayApplication(
            track = megpoidTrack(),
            cursorChain = chain,
            startNoteId = "nasal-note",
            selectedSegments = G2paSyllableSegArray(
                listOf(G2paSyllableSegment("ん", "N"))
            ),
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )

        // The segment setter has already run. Supply the resulting Note
        // fields so the later tail pass observes the updated phoneme state.
        val postSegmentSnapshots = mapOf(
            "nasal-note" to G2paNoteSnapshot(
                lyric = "ん",
                phonemes = "N",
                phonemeWriteBlocked = false,
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID
            ),
            "following-note" to G2paNoteSnapshot(
                lyric = "き",
                phonemes = "",
                phonemeWriteBlocked = false,
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID
            )
        )

        val tailPlan = engine.planJapaneseNasalTailUpdates(
            track = megpoidTrack(),
            cursorChain = chain,
            segmentPlan = segmentPlan,
            postSegmentSnapshotsByNoteId = postSegmentSnapshots,
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )

        assertEquals("part-1", tailPlan.partId)
        assertEquals(960L, tailPlan.positionTick)
        assertEquals(listOf("nasal-note"), tailPlan.updates.map { it.noteId })
        assertEquals("N'", tailPlan.updates.single().update.phonemes)
        assertEquals(0, tailPlan.updates.single().update.cursorIndex)
    }

    @Test
    fun composedJapanesePlanKeepsCandidateAndUsesPostSegmentNasalState() {
        val engine = engineForVersion(major = 5)
        val chain = G2paNoteCursorChainBuilder.build(
            listOf(
                cursorNode("part-1", "nasal-note", 0, "ん"),
                cursorNode("part-1", "following-note", 1, "き")
            )
        ).single()
        val candidates = G2paCandidateSyllableArray(
            listOf(
                G2paSyllableSegCandidate(
                    languageId = 2,
                    syllableSegArray = G2paSyllableSegArray(
                        listOf(G2paSyllableSegment("가", "k a"))
                    )
                ),
                G2paSyllableSegCandidate(
                    languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
                    syllableSegArray = G2paSyllableSegArray(
                        listOf(G2paSyllableSegment("ん", "N"))
                    )
                )
            )
        )
        val postSegmentSnapshots = mapOf(
            "nasal-note" to G2paNoteSnapshot(
                lyric = "ん",
                phonemes = "N",
                phonemeWriteBlocked = false,
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID
            ),
            "following-note" to G2paNoteSnapshot(
                lyric = "き",
                phonemes = "",
                phonemeWriteBlocked = false,
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID
            )
        )

        val plan = engine.planJapaneseSyllableProcessing(
            track = megpoidTrack(),
            cursorChain = chain,
            startNoteId = "nasal-note",
            candidates = candidates,
            candidateIndex = 1,
            postSegmentSnapshotsByNoteId = postSegmentSnapshots,
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )

        assertEquals("part-1", plan.partId)
        assertEquals(960L, plan.positionTick)
        assertEquals(1, plan.candidateIndex)
        assertEquals(G2paJapaneseManagerContract.LANGUAGE_ID, plan.languageId)
        assertEquals(listOf("nasal-note"), plan.segmentApplication.updates.map { it.noteId })
        assertEquals("following-note", plan.nextCursorNoteId)
        assertEquals(listOf("nasal-note"), plan.nasalTail.updates.map { it.noteId })
        assertEquals("N'", plan.nasalTail.updates.single().update.phonemes)
    }

    @Test
    fun writeRequestBatchPreservesSegmentThenTailSetterOrderForSameNote() {
        val engine = engineForVersion(major = 5)
        val chain = G2paNoteCursorChainBuilder.build(
            listOf(
                cursorNode("part-1", "nasal-note", 0, "ん"),
                cursorNode("part-1", "following-note", 1, "き")
            )
        ).single()
        val candidates = G2paCandidateSyllableArray(
            listOf(
                G2paSyllableSegCandidate(
                    languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
                    syllableSegArray = G2paSyllableSegArray(
                        listOf(G2paSyllableSegment("ン", "N"))
                    )
                )
            )
        )
        val postSegmentSnapshots = mapOf(
            "nasal-note" to G2paNoteSnapshot(
                lyric = "ン",
                phonemes = "N",
                phonemeWriteBlocked = false,
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID
            ),
            "following-note" to G2paNoteSnapshot(
                lyric = "き",
                phonemes = "",
                phonemeWriteBlocked = false,
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID
            )
        )
        val writes = engine.planJapaneseNoteWriteRequests(
            track = megpoidTrack(),
            cursorChain = chain,
            startNoteId = "nasal-note",
            candidates = candidates,
            candidateIndex = 0,
            postSegmentSnapshotsByNoteId = postSegmentSnapshots,
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )

        assertEquals(listOf("nasal-note"), writes.segmentWrites.map { it.noteId })
        assertEquals("ン", writes.segmentWrites.single().lyricWrite?.lyric)
        assertEquals(0x0F, writes.segmentWrites.single().lyricWrite?.nativeOptionFlags)
        assertEquals("N", writes.segmentWrites.single().phonemeWrite?.phonemes)
        assertEquals(listOf("nasal-note"), writes.nasalTailWrites.map { it.noteId })
        assertEquals("N'", writes.nasalTailWrites.single().phonemeWrite?.phonemes)
        assertEquals(
            listOf(
                G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
                G2paJapaneseNoteWriteRequest.Stage.NASAL_TAIL
            ),
            writes.orderedWrites.map { it.stage }
        )
        assertEquals(0x0F, writes.orderedWrites[0].phonemeWrite?.nativeOptionFlags)
        assertEquals(0x26, writes.orderedWrites[0].phonemeWrite?.nativeMode)
        assertEquals(true, writes.orderedWrites[0].phonemeWrite?.resetsFirstEditedPhonemePosition)
        assertEquals(true, writes.orderedWrites[0].phonemeWrite?.resetsLastEditedPhonemePosition)
        assertEquals(true, writes.orderedWrites[0].phonemeWrite?.resetsAllEditedPhonemePositions)
        assertEquals(G2paJapaneseManagerContract.LANGUAGE_ID, writes.orderedWrites[1].phonemeWrite?.languageId)
    }

    @Test
    fun aiMegpoidCommitsJapaneseNasalAsAsciiNBackslashNotYenSign() {
        val engine = engineForVersion(major = 7)
        val noteId = "nasal-note"
        val chain = G2paNoteCursorChainBuilder.build(
            listOf(
                cursorNode("part-1", noteId, 0, "ん")
            )
        ).single()
        val candidates = G2paCandidateSyllableArray(
            listOf(
                G2paSyllableSegCandidate(
                    languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
                    syllableSegArray = G2paSyllableSegArray(
                        listOf(G2paSyllableSegment("ん", "N"))
                    )
                )
            )
        )
        val postSegmentSnapshots = mapOf(
            noteId to G2paNoteSnapshot(
                lyric = "ん",
                phonemes = "N",
                phonemeWriteBlocked = false,
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID
            )
        )
        val batch = engine.planJapaneseNoteWriteRequests(
            track = megpoidTrack(),
            cursorChain = chain,
            startNoteId = noteId,
            candidates = candidates,
            candidateIndex = 0,
            postSegmentSnapshotsByNoteId = postSegmentSnapshots,
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )
        val store = G2paJapaneseNoteStateStore.fromCursorChain(chain)
        val project = VeaProject(
            name = "Japanese nasal test",
            tracks = listOf(
                megpoidTrack().copy(
                    clips = listOf(
                        VeaClip(
                            id = "clip-1",
                            name = "Japanese",
                            startBar = 1,
                            lengthBars = 4,
                            notes = listOf(
                                VeaNote(
                                    id = noteId,
                                    startTick = 960,
                                    lengthTick = 480,
                                    lyric = "ん",
                                    phoneme = ""
                                )
                            )
                        )
                    )
                )
            )
        )

        val commit = engine.applyJapaneseNoteWriteRequestsToProject(
            batch = batch,
            noteStateStore = store,
            project = project
        )
        val committedNote = commit.project.tracks.single().clips.single().notes.single()
        val phoneme = committedNote.phoneme

        assertEquals("ん", committedNote.lyric)
        assertEquals("N\\", phoneme)
        assertTrue(G2paJapanesePhonemeSymbols.isExactFixedNasal(phoneme))
        assertEquals(0x005C, phoneme[1].code)
        assertTrue(phoneme.none { it.code == 0x00A5 })
        assertEquals("N\\", store.get(noteId)?.snapshot?.phonemes)
        assertEquals("N\\", commit.application.finalSnapshotsByNoteId[noteId]?.phonemes)
    }

    private fun cursorNode(
        partId: String,
        noteId: String,
        vectorIndex: Int,
        lyric: String
    ) = G2paNoteCursorNode(
        partId = partId,
        noteId = noteId,
        partNoteIndex = vectorIndex,
        positionTick = 960,
        snapshot = G2paNoteSnapshot(
            lyric = lyric,
            phonemes = "",
            phonemeWriteBlocked = false,
            phonemesValid = false,
            languageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )
    )

    @Test
    fun providerIsKeyedByTheTrackVoiceBankIdAndUnknownBanksUseVsmFallback() {
        val engine = engineForVersion(major = 5)
        val unknownTrack = megpoidTrack().copy(singerId = "not-installed")
        val plan = engine.planJapaneseNasalTailUpdates(
            track = unknownTrack,
            cursorNotes = cursorNotes(),
            range = tailRange(),
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )

        // A failed lookup in native VSM falls back to nonzero byte 1.
        assertEquals(
            listOf(G2paJapaneseNasalTailUpdate(
                0,
                "N" + '\\',
                phonemesValid = true,
                languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
                nativeOptionFlags = 0x0F,
                nativeMode = 0x26
            )),
            plan.updates
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsAudioTracksBeforePlanningG2paUpdates() {
        engineForVersion(major = 7).planJapaneseNasalTailUpdates(
            track = megpoidTrack().copy(kind = "AUDIO"),
            cursorNotes = cursorNotes(),
            range = tailRange(),
            managerLanguageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )
    }

    private fun engineForVersion(major: Int): VocaloidAiEngineAdapter {
        val installed = MegpoidV7PackageInstaller.InstalledPackage(
            directory = File("/virtual/voicebanks/ai_megpoid_v7"),
            modelFiles = emptyMap(),
            componentId = "BEAF64G3DYXLRECA",
            manifestFile = File("/virtual/voicebanks/ai_megpoid_v7/BEAF64G3DYXLRECA.vmanifest"),
            manifest = VdmVoiceBankManifest(
                bankName = "AI_Megpoid",
                version = VdmVoiceBankVersion(major, 0, 0)
            )
        )
        return VocaloidAiEngineAdapter.withInstalledMegpoid(installed)
    }

    private fun megpoidTrack() = VeaTrack(
        name = "Vocal 1",
        singerId = "ai_megpoid_v7",
        singerName = "AI Megpoid",
        singerSourceUri = "file:///virtual/voicebanks/ai_megpoid_v7"
    )

    private fun cursorNotes() = listOf(
        G2paNoteSnapshot(
            lyric = "ん",
            phonemes = "",
            phonemeWriteBlocked = false,
            phonemesValid = false,
            languageId = G2paJapaneseManagerContract.LANGUAGE_ID
        ),
        G2paNoteSnapshot(
            lyric = "き",
            phonemes = "",
            phonemeWriteBlocked = false,
            phonemesValid = true,
            languageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )
    )

    private fun tailRange() = G2paJapaneseNasalTailRange(
        startInclusive = 0,
        endExclusive = 1
    )
}
