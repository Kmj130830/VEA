package com.kmj.vea.engine

/**
 * One Japanese G2PA per-segment update resolved to a stable editor Note ID.
 */
data class G2paBoundSyllableSegUpdate(
    val noteId: String,
    val update: G2paNoteUpdate
) {
    init {
        require(noteId.isNotBlank())
    }
}

/**
 * Stable-ID view of VSM's setSyllableSegArrayByLangID result.
 *
 * The native service returns the first unconsumed Note cursor after applying
 * the inner segment array. A null [nextCursorNoteId] represents the native
 * end-of-chain/null cursor. [cursorAdvance] retains the exact bounded chain
 * indices for diagnostics and for the following Japanese tail-range pass.
 *
 * The native Japanese manager also runs tail processing before returning.
 * This object exposes that requirement but does not silently execute a
 * second planner or claim that a native setter was called.
 */
data class G2paBoundSyllableSegArrayApplicationPlan(
    val partId: String,
    val positionTick: Long,
    val startNoteId: String,
    val updates: List<G2paBoundSyllableSegUpdate>,
    val cursorAdvance: G2paNoteCursorAdvance,
    val nextCursorNoteId: String?,
    val requestedSegmentCount: Int,
    val requiresLanguageManagerTailProcessing: Boolean
) {
    init {
        require(partId.isNotBlank())
        require(startNoteId.isNotBlank())
        require(positionTick in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
        require(requestedSegmentCount >= 0)
        require(updates.size <= requestedSegmentCount)
        require(updates.size == cursorAdvance.consumedNoteCount)
        require(updates.map { it.update.cursorIndex } ==
            cursorAdvance.consumedCursorIndices.toList())
        require(updates.map { it.noteId }.distinct().size == updates.size)
        require(
            (cursorAdvance.nextCursorIndex < cursorAdvance.cursorNoteCount) ==
                (nextCursorNoteId != null)
        ) {
            "The returned Note ID must match the first unconsumed cursor or null."
        }
    }

    val unprocessedSegmentCount: Int
        get() = requestedSegmentCount - updates.size
}

/**
 * Binds a read-only Japanese segment-application plan to stable Note IDs and
 * reconstructs the returned cursor from its consumed-Note count.
 */
fun G2paSyllableSegArrayApplicationPlan.bindTo(
    chain: G2paNoteCursorChain,
    startNoteId: String
): G2paBoundSyllableSegArrayApplicationPlan {
    require(partIdMatches(chain)) {
        "The plan's cursor size does not match the supplied MidiPart chain."
    }
    val startIndex = chain.cursorIndexOf(startNoteId)
        ?: throw IllegalArgumentException(
            "Starting Note '$startNoteId' is not in this same-posTick cursor chain."
        )
    require(cursorAdvance.startCursorIndex == startIndex) {
        "The plan was created from a different starting cursor."
    }
    require(cursorAdvance.cursorNoteCount == chain.nodes.size) {
        "The plan was created from a different cursor-chain size."
    }

    val nextIndex = cursorAdvance.nextCursorIndex
    return G2paBoundSyllableSegArrayApplicationPlan(
        partId = chain.partId,
        positionTick = chain.positionTick,
        startNoteId = startNoteId,
        updates = updates.map { update ->
            G2paBoundSyllableSegUpdate(
                noteId = chain.noteIdAt(update.cursorIndex),
                update = update
            )
        },
        cursorAdvance = cursorAdvance,
        nextCursorNoteId = if (nextIndex < chain.nodes.size) {
            chain.noteIdAt(nextIndex)
        } else {
            null
        },
        requestedSegmentCount = requestedSegmentCount,
        requiresLanguageManagerTailProcessing = requiresLanguageManagerTailProcessing
    )
}

private fun G2paSyllableSegArrayApplicationPlan.partIdMatches(
    chain: G2paNoteCursorChain
): Boolean {
    // The planner is index-only; the chain is checked by binding its start
    // index and size below. Keep this method explicit to avoid inventing a
    // hidden Part ID inside the lower-level planner.
    return chain.nodes.isNotEmpty()
}
