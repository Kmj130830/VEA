package com.kmj.vea.engine

/**
 * Stable app-side identity for one Note in a concrete VSM MidiPart.
 *
 * [partNoteIndex] is the Note's index in that MidiPart's Note vector, not a
 * global project or track index. [positionTick] preserves the raw signed
 * 32-bit VSM Note +0x2C posTick value without assigning a Part-local or
 * Sequence-relative origin. The part identity is intentionally opaque:
 * a caller must provide the actual MidiPart identity rather than assuming
 * that an editor Clip ID is interchangeable with it.
 */
data class G2paNoteCursorNode(
    val partId: String,
    val noteId: String,
    val partNoteIndex: Int,
    val positionTick: Long,
    val snapshot: G2paNoteSnapshot
) {
    init {
        require(partId.isNotBlank()) { "MidiPart identity cannot be blank." }
        require(noteId.isNotBlank()) { "Note identity cannot be blank." }
        require(partNoteIndex >= 0) { "MidiPart Note index cannot be negative." }
        require(positionTick in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
            "VSM Note posTick must fit its signed 32-bit field."
        }
    }
}

/**
 * One cursor-reachable same-posTick Note chain inside a single MidiPart.
 *
 * `positionTick` is the raw Note +0x2C posTick value, not a Note-relative
 * phoneme-position offset. Its Part/Sequence origin is not inferred here.
 * Notes are grouped only when both Part identity and this raw value match.
 *
 * Nodes are ordered by their MidiPart Note-vector indices because the native
 * IG2PANote next/previous operations scan that owning vector. [snapshots]
 * provides the bounded list expected by the existing G2PA planners, while
 * [noteIdAt] maps a planner cursor index back to a stable editor Note ID.
 */
data class G2paNoteCursorChain(
    val partId: String,
    val positionTick: Long,
    val nodes: List<G2paNoteCursorNode>
) {
    init {
        require(partId.isNotBlank())
        require(nodes.isNotEmpty()) { "A cursor chain must contain at least one Note." }
        require(nodes.all { it.partId == partId && it.positionTick == positionTick }) {
            "Every cursor-chain Note must belong to the same MidiPart and posTick group."
        }
        require(nodes.zipWithNext().all { (left, right) ->
            left.partNoteIndex < right.partNoteIndex
        }) {
            "Cursor-chain Notes must be in strictly increasing MidiPart vector order."
        }
        require(nodes.map { it.noteId }.distinct().size == nodes.size) {
            "A Note can appear only once in a cursor chain."
        }
    }

    val snapshots: List<G2paNoteSnapshot>
        get() = nodes.map { it.snapshot }

    fun noteIdAt(cursorIndex: Int): String = nodes[cursorIndex].noteId

    fun cursorIndexOf(noteId: String): Int? =
        nodes.indexOfFirst { it.noteId == noteId }.takeIf { it >= 0 }
}

/**
 * Reconstructs the native G2PA cursor partition from explicit MidiPart data.
 *
 * The native next/previous Note cursor is restricted to the owning MidiPart
 * and selects Notes whose Note +0x2C posTick equals the current Note's key.
 * This builder therefore partitions by (partId, positionTick), then orders
 * each chain by the native Part Note-vector index. It never groups by lyric,
 * absolute timeline position alone, or editor Track identity.
 *
 * This layer deliberately does not infer a MidiPart ID or Note-vector index
 * from VEA's Track/Clip model; that concrete binding remains a separate step.
 */
object G2paNoteCursorChainBuilder {
    private data class CursorKey(
        val partId: String,
        val positionTick: Long
    )

    fun build(nodes: List<G2paNoteCursorNode>): List<G2paNoteCursorChain> {
        require(nodes.map { it.partId to it.partNoteIndex }.distinct().size == nodes.size) {
            "MidiPart Note-vector indices must be unique within each Part."
        }
        require(nodes.map { it.partId to it.noteId }.distinct().size == nodes.size) {
            "Note identities must be unique within each Part."
        }

        return nodes
            .groupBy { CursorKey(it.partId, it.positionTick) }
            .map { (key, group) ->
                G2paNoteCursorChain(
                    partId = key.partId,
                    positionTick = key.positionTick,
                    nodes = group.sortedBy { it.partNoteIndex }
                )
            }
            .sortedWith(
                compareBy<G2paNoteCursorChain> { it.partId }
                    .thenBy { it.nodes.first().partNoteIndex }
                    .thenBy { it.positionTick }
            )
    }
}
