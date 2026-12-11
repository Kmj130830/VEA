package com.kmj.vea.engine

import com.kmj.vea.data.VeaTrack

/**
 * Explicit mapping from VEA Note IDs to one concrete VSM MidiPart's Note
 * vector order and stored posTick values.
 *
 * The position values are supplied by the actual Part/Note construction
 * layer. This mapper does not assume whether VSM posTick is Part-local or
 * Sequence-relative, and does not derive it from a Clip's start bar.
 */
data class G2paMidiPartNoteOrder(
    val partId: String,
    val noteIdsInVectorOrder: List<String>,
    val positionTickByNoteId: Map<String, Long>
) {
    init {
        require(partId.isNotBlank()) { "MidiPart identity cannot be blank." }
        require(noteIdsInVectorOrder.isNotEmpty()) {
            "A MidiPart binding must contain at least one Note."
        }
        require(noteIdsInVectorOrder.all { it.isNotBlank() }) {
            "MidiPart Note IDs cannot be blank."
        }
        require(noteIdsInVectorOrder.distinct().size == noteIdsInVectorOrder.size) {
            "A Note ID cannot appear twice in one MidiPart vector."
        }
        require(positionTickByNoteId.keys == noteIdsInVectorOrder.toSet()) {
            "Every Part Note must have exactly one explicit VSM posTick value."
        }
        require(positionTickByNoteId.values.all {
            it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()
        }) {
            "VSM Note posTick values must fit the signed 32-bit field."
        }
    }
}

/**
 * Binds editor Note identities to the native MidiPart membership, vector
 * order, and Note +0x2C posTick values supplied by the Part construction
 * layer. The resulting chains then reproduce VSM's same-Part/same-posTick
 * G2PA cursor partition.
 *
 * This mapper deliberately does not decide whether a VeaClip becomes a
 * MidiPart, whether multiple Clips share a Part, or which origin VSM uses
 * for posTick. The caller provides that concrete native mapping.
 */
object G2paVeaCursorInputMapper {
    fun build(
        track: VeaTrack,
        partOrders: List<G2paMidiPartNoteOrder>,
        snapshotsByNoteId: Map<String, G2paNoteSnapshot>
    ): List<G2paNoteCursorChain> {
        require(track.kind != "AUDIO") {
            "G2PA cursor input requires a vocal or MIDI Track."
        }
        require(partOrders.map { it.partId }.distinct().size == partOrders.size) {
            "Each MidiPart identity must be bound exactly once."
        }

        val trackNotes = track.clips.flatMap { it.notes }
        val allNoteIds = trackNotes.map { note ->
            require(note.id.isNotBlank()) { "Note identity cannot be blank." }
            note.id
        }
        require(allNoteIds.distinct().size == allNoteIds.size) {
            "Duplicate Note IDs appear in the Track."
        }

        val boundNoteIds = partOrders.flatMap { it.noteIdsInVectorOrder }
        require(boundNoteIds.distinct().size == boundNoteIds.size) {
            "A VEA Note cannot belong to more than one native MidiPart."
        }
        require(boundNoteIds.toSet() == allNoteIds.toSet()) {
            "MidiPart bindings must cover every Track Note exactly once."
        }
        require(snapshotsByNoteId.keys == allNoteIds.toSet()) {
            "G2PA snapshots must exist for exactly the Track's Note IDs."
        }

        val cursorNodes = partOrders.flatMap { part ->
            part.noteIdsInVectorOrder.mapIndexed { index, noteId ->
                G2paNoteCursorNode(
                    partId = part.partId,
                    noteId = noteId,
                    partNoteIndex = index,
                    positionTick = part.positionTickByNoteId.getValue(noteId),
                    snapshot = snapshotsByNoteId.getValue(noteId)
                )
            }
        }
        return G2paNoteCursorChainBuilder.build(cursorNodes)
    }
}
