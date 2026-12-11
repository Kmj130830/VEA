package com.kmj.vea.engine

import com.kmj.vea.data.VeaClip
import com.kmj.vea.data.VeaNote
import com.kmj.vea.data.VeaTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class G2paVeaCursorInputMapperTest {
    @Test
    fun partitionsByExplicitPartAndPosTickAndOrdersByPartVectorIndex() {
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
        val snapshots = track.clips.flatMap { it.notes }.associate { note ->
            note.id to snapshot(note.lyric)
        }

        val chains = G2paVeaCursorInputMapper.build(
            track = track,
            partOrders = listOf(
                // The Part builder explicitly decides that two Clips share
                // this Part and have the same stored Note posTick.
                G2paMidiPartNoteOrder(
                    partId = "native-part-1",
                    noteIdsInVectorOrder = listOf("clip-1-note", "clip-2-note", "later-note"),
                    positionTickByNoteId = mapOf(
                        "clip-1-note" to 0L,
                        "clip-2-note" to 0L,
                        "later-note" to 480L
                    )
                ),
                // An equal or related tick in another Part stays isolated.
                G2paMidiPartNoteOrder(
                    partId = "native-part-2",
                    noteIdsInVectorOrder = listOf("clip-3-note"),
                    positionTickByNoteId = mapOf("clip-3-note" to 0L)
                )
            ),
            snapshotsByNoteId = snapshots
        )

        assertEquals(3, chains.size)
        val samePositionChain = chains.single {
            it.partId == "native-part-1" && it.positionTick == 0L
        }
        assertEquals(
            listOf("clip-1-note", "clip-2-note"),
            samePositionChain.nodes.map { it.noteId }
        )
        assertEquals(listOf("ん", "き"), samePositionChain.snapshots.map { it.lyric })

        val otherPartChain = chains.single {
            it.partId == "native-part-2" && it.positionTick == 0L
        }
        assertEquals(listOf("clip-3-note"), otherPartChain.nodes.map { it.noteId })

        assertEquals(
            listOf("later-note"),
            chains.single {
                it.partId == "native-part-1" && it.positionTick == 480L
            }.nodes.map { it.noteId }
        )
    }

    @Test
    fun preservesSuppliedPosTickInsteadOfRecomputingFromClipBarOffset() {
        val note = VeaNote(id = "bar-two-note", startTick = 120, lyric = "あ")
        val track = VeaTrack(
            id = "vocal",
            name = "Vocal",
            clips = listOf(
                VeaClip(
                    id = "clip",
                    name = "At bar two",
                    startBar = 2,
                    lengthBars = 2,
                    notes = listOf(note)
                )
            )
        )

        val chains = G2paVeaCursorInputMapper.build(
            track = track,
            partOrders = listOf(
                G2paMidiPartNoteOrder(
                    partId = "native-part",
                    noteIdsInVectorOrder = listOf(note.id),
                    positionTickByNoteId = mapOf(note.id to 333L)
                )
            ),
            snapshotsByNoteId = mapOf(note.id to snapshot("あ"))
        )

        // The explicit Part/Note constructor value is authoritative here.
        // The mapper does not assume Clip startBar + note.startTick.
        assertEquals(333L, chains.single().positionTick)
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
        val snapshots = mapOf(one.id to snapshot("あ"), two.id to snapshot("い"))

        assertThrows(IllegalArgumentException::class.java) {
            G2paVeaCursorInputMapper.build(
                track,
                listOf(
                    G2paMidiPartNoteOrder(
                        "part",
                        listOf(one.id),
                        mapOf(one.id to 0L)
                    )
                ),
                snapshots
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            G2paVeaCursorInputMapper.build(
                track,
                listOf(
                    G2paMidiPartNoteOrder(
                        "part-1",
                        listOf(one.id, two.id),
                        mapOf(one.id to 0L, two.id to 480L)
                    ),
                    G2paMidiPartNoteOrder(
                        "part-2",
                        listOf(two.id),
                        mapOf(two.id to 480L)
                    )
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

        assertThrows(IllegalArgumentException::class.java) {
            G2paVeaCursorInputMapper.build(
                track,
                listOf(
                    G2paMidiPartNoteOrder(
                        "same-part",
                        listOf(note.id),
                        mapOf(note.id to 0L)
                    ),
                    G2paMidiPartNoteOrder(
                        "same-part",
                        listOf(note.id),
                        mapOf(note.id to 0L)
                    )
                ),
                mapOf(note.id to snapshot("あ"))
            )
        }

        assertThrows(IllegalArgumentException::class.java) {
            G2paVeaCursorInputMapper.build(
                track,
                listOf(
                    G2paMidiPartNoteOrder(
                        "part",
                        listOf(note.id),
                        mapOf(note.id to 0L)
                    )
                ),
                emptyMap()
            )
        }
    }

    @Test
    fun rejectsPosTickOutsideTheNativeSignedIntRange() {
        assertThrows(IllegalArgumentException::class.java) {
            G2paMidiPartNoteOrder(
                partId = "part",
                noteIdsInVectorOrder = listOf("note"),
                positionTickByNoteId = mapOf("note" to 0x1_0000_0000L)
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
