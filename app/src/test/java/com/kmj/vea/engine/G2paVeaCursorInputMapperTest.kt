package com.kmj.vea.engine

import com.kmj.vea.data.VeaClip
import com.kmj.vea.data.VeaNote
import com.kmj.vea.data.VeaProject
import com.kmj.vea.data.VeaTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class G2paVeaCursorInputMapperTest {
    @Test
    fun usesAbsoluteSequenceTickAndExplicitPartMembership() {
        val samePartFirst = VeaNote(id = "clip-1-note", startTick = 0, lyric = "ん")
        val samePartSecond = VeaNote(id = "clip-2-note", startTick = 0, lyric = "き")
        val otherPart = VeaNote(id = "clip-3-note", startTick = 0, lyric = "く")
        val laterInClip = VeaNote(id = "later-note", startTick = 480, lyric = "け")
        val track = VeaTrack(
            id = "vocal",
            name = "Vocal",
            clips = listOf(
                VeaClip(
                    id = "clip-1",
                    name = "First",
                    startBar = 1,
                    lengthBars = 1,
                    notes = listOf(samePartFirst, laterInClip)
                ),
                VeaClip(
                    id = "clip-2",
                    name = "Second",
                    startBar = 1,
                    lengthBars = 1,
                    notes = listOf(samePartSecond)
                ),
                VeaClip(
                    id = "clip-3",
                    name = "Third",
                    startBar = 2,
                    lengthBars = 1,
                    notes = listOf(otherPart)
                )
            )
        )
        val project = VeaProject(tracks = listOf(track))
        val snapshots = track.clips.flatMap { it.notes }.associate { note ->
            note.id to snapshot(note.lyric)
        }

        val chains = G2paVeaCursorInputMapper.build(
            project = project,
            track = track,
            partOrders = listOf(
                // One actual Part may contain Notes from more than one Clip.
                G2paMidiPartNoteOrder(
                    partId = "native-part-1",
                    noteIdsInVectorOrder = listOf("clip-1-note", "clip-2-note", "later-note")
                ),
                // Same sequence tick but another Part must remain isolated.
                G2paMidiPartNoteOrder(
                    partId = "native-part-2",
                    noteIdsInVectorOrder = listOf("clip-3-note")
                )
            ),
            snapshotsByNoteId = snapshots
        )

        assertEquals(3, chains.size)
        val samePositionChain = chains.single {
            it.partId == "native-part-1" && it.positionTick == 0L
        }
        assertEquals(listOf("clip-1-note", "clip-2-note"), samePositionChain.nodes.map { it.noteId })
        assertEquals(
            1_920L,
            chains.single {
                it.partId == "native-part-2" && it.positionTick == 1_920L
            }.positionTick
        )
        assertEquals(
            480L,
            chains.single {
                it.partId == "native-part-1" && it.positionTick == 480L
            }.positionTick
        )
    }

    @Test
    fun usesTimeSignatureWhenAddingClipBarOffset() {
        val note = VeaNote(id = "bar-two-note", startTick = 120, lyric = "あ")
        val track = VeaTrack(
            id = "vocal",
            name = "Vocal",
            clips = listOf(
                VeaClip("clip", "At bar two", startBar = 2, lengthBars = 2, notes = listOf(note))
            )
        )
        val chains = G2paVeaCursorInputMapper.build(
            project = VeaProject(
                numerator = 3,
                denominator = 4,
                tracks = listOf(track)
            ),
            track = track,
            partOrders = listOf(G2paMidiPartNoteOrder("part", listOf(note.id))),
            snapshotsByNoteId = mapOf(note.id to snapshot("あ"))
        )

        // 3/4 gives 1,440 ticks per bar: 1,440 + 120.
        assertEquals(1_560L, chains.single().positionTick)
    }

    @Test
    fun rejectsMissingOrDuplicatedPartMembership() {
        val one = VeaNote(id = "one", startTick = 0)
        val two = VeaNote(id = "two", startTick = 480)
        val track = VeaTrack(
            id = "vocal",
            name = "Vocal",
            clips = listOf(VeaClip("clip", "Clip", 1, 4, listOf(one, two)))
        )
        val project = VeaProject(tracks = listOf(track))
        val snapshots = mapOf(one.id to snapshot("あ"), two.id to snapshot("い"))

        assertThrows(IllegalArgumentException::class.java) {
            G2paVeaCursorInputMapper.build(
                project,
                track,
                listOf(G2paMidiPartNoteOrder("part", listOf(one.id))),
                snapshots
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            G2paVeaCursorInputMapper.build(
                project,
                track,
                listOf(
                    G2paMidiPartNoteOrder("part-1", listOf(one.id, two.id)),
                    G2paMidiPartNoteOrder("part-2", listOf(two.id))
                ),
                snapshots
            )
        }
    }

    @Test
    fun rejectsMissingSnapshotAndDuplicatePartIds() {
        val note = VeaNote(id = "one", startTick = 0)
        val track = VeaTrack(
            id = "vocal",
            name = "Vocal",
            clips = listOf(VeaClip("clip", "Clip", 1, 1, listOf(note)))
        )
        val project = VeaProject(tracks = listOf(track))

        assertThrows(IllegalArgumentException::class.java) {
            G2paVeaCursorInputMapper.build(
                project,
                track,
                listOf(
                    G2paMidiPartNoteOrder("same-part", listOf(note.id)),
                    G2paMidiPartNoteOrder("same-part", listOf(note.id))
                ),
                mapOf(note.id to snapshot("あ"))
            )
        }

        assertThrows(IllegalArgumentException::class.java) {
            G2paVeaCursorInputMapper.build(
                project,
                track,
                listOf(G2paMidiPartNoteOrder("part", listOf(note.id))),
                emptyMap()
            )
        }
    }

    private fun snapshot(lyric: String) = G2paNoteSnapshot(
        lyric = lyric,
        phonemes = "",
        phonemeWriteBlocked = false,
        phonemesValid = false,
        languageId = 7
    )
}
