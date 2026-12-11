package com.kmj.vea.engine

import com.kmj.vea.data.VeaProject
import com.kmj.vea.data.VeaTrack

/**
 * Explicit mapping from VEA Note IDs to the concrete Note-vector order that
 * will be used when creating one VSM MidiPart.
 *
 * One entry may contain Notes from multiple VeaClips when the native Part
 * builder deliberately places them in the same MidiPart. Conversely, one
 * VeaClip may be represented by multiple entries if the native builder splits
 * it into multiple MidiParts. The mapper does not decide that policy.
 */
data class G2paMidiPartNoteOrder(
    val partId: String,
    val noteIdsInVectorOrder: List<String>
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
    }
}

/**
 * Binds the editor's Note/Clip timeline to explicitly supplied native Part
 * membership and Part Note-vector order before constructing G2PA cursors.
 *
 * VEA note.startTick is Clip-relative. VSM's Note +0x2C posTick is carried as
 * an absolute Sequence tick, so the Clip's bar placement is added using the
 * same 480-PPQ/time-signature calculation as VsmMidiInputScheduler.
 *
 * The caller supplies [partOrders] from the actual MidiPart construction
 * plan. This prevents accidental assumptions that Track == Part, Clip == Part,
 * or that two Notes with the same absolute tick belong to the same Part.
 */
object G2paVeaCursorInputMapper {
    private data class VeaNotePosition(
        val absoluteSequenceTick: Long
    )

    fun build(
        project: VeaProject,
        track: VeaTrack,
        partOrders: List<G2paMidiPartNoteOrder>,
        snapshotsByNoteId: Map<String, G2paNoteSnapshot>
    ): List<G2paNoteCursorChain> {
        require(project.tracks.any { it.id == track.id }) {
            "The supplied Track must belong to the Project."
        }
        require(track.kind != "AUDIO") {
            "G2PA cursor input requires a vocal or MIDI Track."
        }
        require(project.numerator in 1..32 && project.denominator in 1..32) {
            "Invalid project time signature."
        }
        require(partOrders.map { it.partId }.distinct().size == partOrders.size) {
            "Each MidiPart identity must be bound exactly once."
        }

        val ticksPerBar = (
            VsmTempoMap.TICKS_PER_QUARTER.toLong() *
                project.numerator.toLong() * 4L /
                project.denominator.toLong()
            )
        require(ticksPerBar > 0L) { "Time signature produced an empty bar." }

        val positionsByNoteId = LinkedHashMap<String, VeaNotePosition>()
        for (clip in track.clips) {
            require(clip.startBar >= 1) {
                "Clip '${clip.id}' has a start bar before bar 1."
            }
            val clipStartTick = Math.multiplyExact(
                clip.startBar.toLong() - 1L,
                ticksPerBar
            )
            for (note in clip.notes) {
                require(note.id.isNotBlank()) { "Note identity cannot be blank." }
                require(note.startTick >= 0) {
                    "Note '${note.id}' has a negative Clip-relative start tick."
                }
                val absoluteTick = Math.addExact(
                    clipStartTick,
                    note.startTick.toLong()
                )
                require(absoluteTick in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
                    "Note '${note.id}' posTick exceeds VSM's signed 32-bit range."
                }
                require(positionsByNoteId.put(
                    note.id,
                    VeaNotePosition(absoluteSequenceTick = absoluteTick)
                ) == null) {
                    "Duplicate Note ID '${note.id}' appears in the Track."
                }
            }
        }

        val allNoteIds = positionsByNoteId.keys
        val boundNoteIds = partOrders.flatMap { it.noteIdsInVectorOrder }
        require(boundNoteIds.distinct().size == boundNoteIds.size) {
            "A VEA Note cannot belong to more than one native MidiPart."
        }
        require(boundNoteIds.toSet() == allNoteIds) {
            "MidiPart bindings must cover every Track Note exactly once."
        }
        require(snapshotsByNoteId.keys == allNoteIds) {
            "G2PA snapshots must exist for exactly the Track's Note IDs."
        }

        val cursorNodes = partOrders.flatMap { part ->
            part.noteIdsInVectorOrder.mapIndexed { index, noteId ->
                G2paNoteCursorNode(
                    partId = part.partId,
                    noteId = noteId,
                    partNoteIndex = index,
                    positionTick = positionsByNoteId.getValue(noteId).absoluteSequenceTick,
                    snapshot = snapshotsByNoteId.getValue(noteId)
                )
            }
        }
        return G2paNoteCursorChainBuilder.build(cursorNodes)
    }
}
