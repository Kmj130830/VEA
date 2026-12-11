package com.kmj.vea.engine

/**
 * A G2PA tail update resolved from its temporary cursor index to an editor
 * Note identity. The nested update retains the native setter arguments.
 */
data class G2paBoundJapaneseNasalTailUpdate(
    val noteId: String,
    val update: G2paJapaneseNasalTailUpdate
) {
    init {
        require(noteId.isNotBlank())
    }
}

/**
 * Read-only Japanese tail plan bound to one concrete MidiPart and its Notes.
 *
 * Cursor indices are still retained inside each [update] for diagnostics,
 * but [noteId] is the stable key a later mutation adapter should target.
 */
data class G2paBoundJapaneseNasalTailUpdatePlan(
    val partId: String,
    val positionTick: Long,
    val range: G2paJapaneseNasalTailRange,
    val updates: List<G2paBoundJapaneseNasalTailUpdate>
) {
    init {
        require(partId.isNotBlank())
        require(positionTick in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
        require(updates.all { it.update.cursorIndex in range.cursorIndices })
        require(updates.map { it.noteId }.distinct().size == updates.size)
    }
}

/**
 * Converts a planner's bounded cursor-index updates into stable Note IDs.
 * This performs no Note mutation or native setter call.
 */
fun G2paJapaneseNasalTailUpdatePlan.bindTo(
    chain: G2paNoteCursorChain
): G2paBoundJapaneseNasalTailUpdatePlan {
    require(range.endExclusive <= chain.nodes.size) {
        "The planned cursor range exceeds the bound MidiPart chain."
    }
    return G2paBoundJapaneseNasalTailUpdatePlan(
        partId = chain.partId,
        positionTick = chain.positionTick,
        range = range,
        updates = updates.map { update ->
            G2paBoundJapaneseNasalTailUpdate(
                noteId = chain.noteIdAt(update.cursorIndex),
                update = update
            )
        }
    )
}
