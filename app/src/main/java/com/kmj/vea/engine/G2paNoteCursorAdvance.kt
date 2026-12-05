package com.kmj.vea.engine

/**
 * App-side representation of the Note cursor returned by a G2PA operation.
 *
 * The recovered IG2PANote +0x10 implementation does not blindly advance
 * through every Note in the MidiPart. It searches for the next Note whose
 * internal grouping key at Note +0x2C matches the current Note. Therefore
 * [cursorNoteCount] is the length of the caller-supplied cursor-reachable
 * chain, not the total number of Notes in the MidiPart.
 *
 * Android does not retain native pointers, so this value represents that
 * bounded cursor against a stable ordered list built from the recovered
 * traversal relation. It does not map outer G2PA candidate indices to Notes.
 */
data class G2paNoteCursorAdvance(
    val startCursorIndex: Int,
    val consumedNoteCount: Int,
    val cursorNoteCount: Int
) {
    init {
        require(cursorNoteCount >= 0) {
            "Cursor Note count cannot be negative."
        }
        require(startCursorIndex in 0..cursorNoteCount) {
            "Start cursor index must identify a Note or the end cursor."
        }
        require(consumedNoteCount in 0..(cursorNoteCount - startCursorIndex)) {
            "Consumed Note count cannot advance beyond the cursor-reachable chain."
        }
    }

    /** Index of the first cursor-reachable Note not consumed by this operation. */
    val nextCursorIndex: Int
        get() = startCursorIndex + consumedNoteCount

    /** Half-open cursor-index range consumed by this operation. */
    val consumedCursorIndices: IntRange
        get() = startCursorIndex until nextCursorIndex
}
