package com.kmj.vea.engine

import com.kmj.vea.data.VeaClip
import com.kmj.vea.data.VeaNote
import com.kmj.vea.data.VeaProject
import com.kmj.vea.data.VeaTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class G2paJapaneseNoteStateStoreTest {
    @Test
    fun appliesBatchToTargetNoteAndKeepsOtherNotesInStore() {
        val target = note("note-a", "part-1", 960L, "ん", "old")
        val untouched = note("note-b", "part-1", 1440L, "き", "ki")
        val store = G2paJapaneseNoteStateStore(listOf(target, untouched))

        val application = store.apply(
            batch(
                partId = "part-1",
                positionTick = 960L,
                request = G2paJapaneseNoteWriteRequest(
                    noteId = "note-a",
                    stage = G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
                    lyricWrite = G2paJapaneseLyricWriteRequest(
                        "ン",
                        G2paJapaneseLyricWriteContract.NATIVE_OPTION_FLAGS
                    ),
                    phonemeWrite = G2paJapanesePhonemeWriteRequest(
                        phonemes = "N",
                        phonemesValid = true,
                        languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
                        nativeOptionFlags = 0x0F,
                        nativeMode = 0x26
                    )
                )
            )
        )

        assertEquals("ン", store.get("note-a")?.snapshot?.lyric)
        assertEquals("N", store.get("note-a")?.snapshot?.phonemes)
        assertNotNull(store.get("note-b"))
        assertEquals("ki", store.get("note-b")?.snapshot?.phonemes)
        assertEquals(setOf("note-a"), application.updatedNotesById.keys)
        assertEquals(setOf("note-a", "note-b"), store.snapshot().keys)
        assertEquals("old", target.snapshot.phonemes)
    }

    @Test
    fun failedBatchValidationLeavesTheEntireStoreUnchanged() {
        val target = note("note-a", "part-1", 960L, "ん", "old")
        val untouched = note("note-b", "part-1", 1440L, "き", "ki")
        val store = G2paJapaneseNoteStateStore(listOf(target, untouched))
        val before = store.snapshot()

        assertThrows(IllegalArgumentException::class.java) {
            store.apply(
                batch(
                    partId = "different-part",
                    positionTick = 960L,
                    request = G2paJapaneseNoteWriteRequest(
                        noteId = "note-a",
                        stage = G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
                        lyricWrite = G2paJapaneseLyricWriteRequest(
                            "ン",
                            G2paJapaneseLyricWriteContract.NATIVE_OPTION_FLAGS
                        )
                    )
                )
            )
        }

        assertEquals(before, store.snapshot())
    }

    @Test
    fun supportsFreshSnapshotUpsertAndRemoval() {
        val initial = note("note-a", "part-1", 960L, "ん", "N")
        val store = G2paJapaneseNoteStateStore(listOf(initial))
        val edited = initial.copy(
            snapshot = initial.snapshot.copy(lyric = "ン", phonemes = "N'")
        )

        store.upsert(edited)

        assertEquals("ン", store.get("note-a")?.snapshot?.lyric)
        assertTrue(store.remove("note-a"))
        assertFalse(store.remove("note-a"))
        assertNull(store.get("note-a"))
    }

    @Test
    fun atomicallyAppliesBatchToStoreAndProjectValue() {
        val initial = note("note-a", "part-1", 960L, "ん", "old")
        val store = G2paJapaneseNoteStateStore(listOf(initial))
        val project = projectWithNote(
            VeaNote(id = "note-a", startTick = 960, lyric = "ん", phoneme = "old")
        )
        val batch = batch(
            partId = "part-1",
            positionTick = 960L,
            request = G2paJapaneseNoteWriteRequest(
                noteId = "note-a",
                stage = G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
                lyricWrite = G2paJapaneseLyricWriteRequest(
                    "ン",
                    G2paJapaneseLyricWriteContract.NATIVE_OPTION_FLAGS
                ),
                phonemeWrite = G2paJapanesePhonemeWriteRequest(
                    phonemes = "N",
                    phonemesValid = true,
                    languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
                    nativeOptionFlags = 0x0F,
                    nativeMode = 0x26
                )
            )
        )

        val commit = store.applyToProject(batch, project)

        val projectNote = commit.project.tracks.single().clips.single().notes.single()
        assertEquals("ン", projectNote.lyric)
        assertEquals("N", projectNote.phoneme)
        assertEquals("ン", store.get("note-a")?.snapshot?.lyric)
        assertEquals("N", store.get("note-a")?.snapshot?.phonemes)
        assertEquals(2, commit.application.writeResults.size)
    }

    @Test
    fun missingProjectNoteDoesNotCommitTheStoreTransition() {
        val initial = note("note-a", "part-1", 960L, "ん", "old")
        val store = G2paJapaneseNoteStateStore(listOf(initial))
        val before = store.snapshot()
        val project = projectWithNote(
            VeaNote(id = "different-note", startTick = 960, lyric = "あ")
        )
        val batch = batch(
            partId = "part-1",
            positionTick = 960L,
            request = G2paJapaneseNoteWriteRequest(
                noteId = "note-a",
                stage = G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
                lyricWrite = G2paJapaneseLyricWriteRequest(
                    "ン",
                    G2paJapaneseLyricWriteContract.NATIVE_OPTION_FLAGS
                )
            )
        )

        assertThrows(IllegalArgumentException::class.java) {
            store.applyToProject(batch, project)
        }

        assertEquals(before, store.snapshot())
    }

    @Test
    fun rejectsDuplicateNoteIdentityDuringStoreConstruction() {
        val first = note("same-id", "part-1", 960L, "ん", "N")
        val second = note("same-id", "part-1", 960L, "ん", "N'")

        assertThrows(IllegalArgumentException::class.java) {
            G2paJapaneseNoteStateStore(listOf(first, second))
        }
    }

    @Test
    fun seedsStoreFromExactCursorChainAndOptionalPositionSnapshots() {
        val chain = G2paNoteCursorChainBuilder.build(
            listOf(
                G2paNoteCursorNode(
                    partId = "part-native",
                    noteId = "note-a",
                    partNoteIndex = 3,
                    positionTick = 1234L,
                    snapshot = G2paNoteSnapshot(
                        lyric = "ん",
                        phonemes = "N",
                        phonemeWriteBlocked = false,
                        phonemesValid = true,
                        languageId = G2paJapaneseManagerContract.LANGUAGE_ID
                    )
                ),
                G2paNoteCursorNode(
                    partId = "part-native",
                    noteId = "note-b",
                    partNoteIndex = 8,
                    positionTick = 1234L,
                    snapshot = G2paNoteSnapshot(
                        lyric = "き",
                        phonemes = "k i",
                        phonemeWriteBlocked = true,
                        phonemesValid = true,
                        languageId = G2paJapaneseManagerContract.LANGUAGE_ID
                    )
                )
            )
        ).single()
        val positions = VsmNotePhonemePositionSnapshot(
            originalRawU32 = listOf(0L, 120L, 240L),
            editedOverrides = listOf(VsmEditedPhonemePositionOverride(1, 135L))
        )

        val store = G2paJapaneseNoteStateStore.fromCursorChain(
            chain = chain,
            phonemePositionsByNoteId = mapOf("note-a" to positions)
        )

        assertEquals(setOf("note-a", "note-b"), store.snapshot().keys)
        assertEquals("part-native", store.get("note-a")?.partId)
        assertEquals(1234L, store.get("note-a")?.positionTick)
        assertEquals(true, store.get("note-b")?.snapshot?.phonemeWriteBlocked)
        assertEquals(listOf(135L), store.get("note-a")
            ?.phonemePositions?.editedOverrides?.map { it.rawValueU32 })
        assertTrue(store.get("note-b")?.phonemePositions?.editedOverrides?.isEmpty() == true)
    }

    @Test
    fun cursorFactoryRejectsPositionSnapshotsForNotesOutsideTheChain() {
        val chain = G2paNoteCursorChainBuilder.build(
            listOf(
                G2paNoteCursorNode(
                    partId = "part-native",
                    noteId = "note-a",
                    partNoteIndex = 3,
                    positionTick = 1234L,
                    snapshot = G2paNoteSnapshot(
                        lyric = "ん",
                        phonemes = "N",
                        phonemeWriteBlocked = false,
                        phonemesValid = true,
                        languageId = G2paJapaneseManagerContract.LANGUAGE_ID
                    )
                )
            )
        ).single()

        assertThrows(IllegalArgumentException::class.java) {
            G2paJapaneseNoteStateStore.fromCursorChain(
                chain = chain,
                phonemePositionsByNoteId = mapOf(
                    "note-outside" to VsmNotePhonemePositionSnapshot(emptyList(), emptyList())
                )
            )
        }
    }

    private fun projectWithNote(note: VeaNote) = VeaProject(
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
                        notes = listOf(note)
                    )
                )
            )
        )
    )

    private fun batch(
        partId: String,
        positionTick: Long,
        request: G2paJapaneseNoteWriteRequest
    ) = G2paJapaneseNoteWriteBatch(
        partId = partId,
        positionTick = positionTick,
        candidateIndex = 0,
        languageId = G2paJapaneseManagerContract.LANGUAGE_ID,
        nextCursorNoteId = null,
        segmentWrites = listOf(request),
        nasalTailWrites = emptyList()
    )

    private fun note(
        id: String,
        partId: String,
        positionTick: Long,
        lyric: String,
        phonemes: String
    ) = G2paJapaneseOwnedNoteState(
        noteId = id,
        partId = partId,
        positionTick = positionTick,
        snapshot = G2paNoteSnapshot(
            lyric = lyric,
            phonemes = phonemes,
            phonemeWriteBlocked = false,
            phonemesValid = true,
            languageId = G2paJapaneseManagerContract.LANGUAGE_ID
        )
    )
}
