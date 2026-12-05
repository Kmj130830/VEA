package com.kmj.vea.engine

/**
 * App-side representation of the Note cursor returned by a G2PA operation.
 *
 * Native VSM passes an IG2PANote cursor and advances it by the consumed-Note
 * count reported by the language manager. Android does not retain native
 * pointers, so this value represents that cursor against a caller-supplied,
 * stable ordered Note list.
 *
 * This does not map SyllableSegArrayArray indices to Note indices and does
 * not assign timing to any syllable or phoneme.
 */
data class G2paNoteCursorAdvance(
    val startNoteIndex: Int,
    val consumedNoteCount: Int,
    val noteCount: Int
) {
    init {
        require(noteCount >= 0) {
            "Note count cannot be negative."
        }
        require(startNoteIndex in 0..noteCount) {
            "Start Note index must identify a Note or the end cursor."
        }
        require(consumedNoteCount in 0..(noteCount - startNoteIndex)) {
            "Consumed Note count cannot advance beyond the ordered Note list."
        }
    }

    /** Index of the first Note not consumed by this G2PA operation. */
    val nextNoteIndex: Int
        get() = startNoteIndex + consumedNoteCount

    /** Half-open Note-index range consumed by this operation. */
    val consumedNoteIndices: IntRange
        get() = startNoteIndex until nextNoteIndex
}
