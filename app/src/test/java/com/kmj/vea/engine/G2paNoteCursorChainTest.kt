package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class G2paNoteCursorChainTest {
    @Test
    fun partitionsByPartAndPosTickAndOrdersByPartVectorIndex() {
        val chains = G2paNoteCursorChainBuilder.build(
            listOf(
                node(part = "part-A", id = "a-later-index", index = 8, pos = 960, lyric = "き"),
                node(part = "part-B", id = "b-same-pos", index = 2, pos = 960, lyric = "く"),
                node(part = "part-A", id = "a-other-pos", index = 9, pos = 1440, lyric = "け"),
                node(part = "part-A", id = "a-earlier-index", index = 4, pos = 960, lyric = "ん")
            )
        )

        assertEquals(3, chains.size)

        val partA960 = chains.single { it.partId == "part-A" && it.positionTick == 960L }
        assertEquals(
            listOf("a-earlier-index", "a-later-index"),
            partA960.nodes.map { it.noteId }
        )
        assertEquals(listOf("ん", "き"), partA960.snapshots.map { it.lyric })

        // The same posTick in another MidiPart is a different native cursor chain.
        val partB960 = chains.single { it.partId == "part-B" && it.positionTick == 960L }
        assertEquals(listOf("b-same-pos"), partB960.nodes.map { it.noteId })

        // A different posTick in the same MidiPart is also a separate chain.
        val partA1440 = chains.single { it.partId == "part-A" && it.positionTick == 1440L }
        assertEquals(listOf("a-other-pos"), partA1440.nodes.map { it.noteId })
    }

    @Test
    fun plannerCursorIndicesMapBackToStableNoteIds() {
        val chain = G2paNoteCursorChainBuilder.build(
            listOf(
                node(part = "part-1", id = "note-20", index = 20, pos = 480, lyric = "き"),
                node(part = "part-1", id = "note-10", index = 10, pos = 480, lyric = "ん")
            )
        ).single()

        val plan = G2paSyllableSegArrayPlanner.plan(
            selectedSegments = G2paSyllableSegArray(
                listOf(
                    G2paSyllableSegment("ん", "N"),
                    G2paSyllableSegment("き", "k i")
                )
            ),
            cursorNotes = chain.snapshots,
            startCursorIndex = 0,
            managerLanguageId = 7
        )

        assertEquals(listOf(0, 1), plan.updates.map { it.cursorIndex })
        assertEquals(
            listOf("note-10", "note-20"),
            plan.updates.map { chain.noteIdAt(it.cursorIndex) }
        )
        assertEquals(1, chain.cursorIndexOf("note-20"))
        assertEquals(null, chain.cursorIndexOf("missing"))
    }

    @Test
    fun rejectsDuplicatePartVectorIndicesAndDuplicateNoteIdentity() {
        assertThrows(IllegalArgumentException::class.java) {
            G2paNoteCursorChainBuilder.build(
                listOf(
                    node("part-1", "note-a", 3, 120, "あ"),
                    node("part-1", "note-b", 3, 240, "い")
                )
            )
        }

        assertThrows(IllegalArgumentException::class.java) {
            G2paNoteCursorChainBuilder.build(
                listOf(
                    node("part-1", "same-note", 3, 120, "あ"),
                    node("part-1", "same-note", 4, 240, "い")
                )
            )
        }
    }

    @Test
    fun cursorChainsCannotMixPartOrPositionKeys() {
        val first = node("part-1", "note-a", 0, 120, "あ")
        val wrongPart = node("part-2", "note-b", 1, 120, "い")
        val wrongPosition = node("part-1", "note-c", 2, 240, "う")

        assertThrows(IllegalArgumentException::class.java) {
            G2paNoteCursorChain(
                partId = "part-1",
                positionTick = 120,
                nodes = listOf(first, wrongPart)
            )
        }

        assertThrows(IllegalArgumentException::class.java) {
            G2paNoteCursorChain(
                partId = "part-1",
                positionTick = 120,
                nodes = listOf(first, wrongPosition)
            )
        }
    }

    private fun node(
        part: String,
        id: String,
        index: Int,
        pos: Long,
        lyric: String
    ) = G2paNoteCursorNode(
        partId = part,
        noteId = id,
        partNoteIndex = index,
        positionTick = pos,
        snapshot = G2paNoteSnapshot(
            lyric = lyric,
            phonemes = "",
            phonemeWriteBlocked = false,
            phonemesValid = false,
            languageId = 7
        )
    )
}
