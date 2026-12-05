package com.kmj.vea.engine

/**
 * One Note-targeted update derived from a selected G2PA SyllableSegArray.
 *
 * The Japanese G2PA manager consumes the inner array in order: segment i is
 * applied to the current IG2PANote cursor, then the cursor advances. The
 * booleans mirror the manager's observed conditional setters; this value does
 * not execute a native VSM setter.
 */
data class G2paNoteUpdate(
    val noteIndex: Int,
    val syllable: String,
    val phonemes: String,
    val setLyric: Boolean,
    val setPhonemes: Boolean
) {
    init {
        require(noteIndex >= 0) {
            "Note index cannot be negative."
        }
    }
}

/**
 * A deterministic app-side plan for applying one inner G2PA syllable array.
 *
 * This planner models the per-item sequential Note mapping recovered in the
 * language manager. It deliberately accepts one SyllableSegArray, not the
 * outer SyllableSegArrayArray candidate collection.
 */
data class G2paSyllableSegArrayApplicationPlan(
    val updates: List<G2paNoteUpdate>,
    val cursorAdvance: G2paNoteCursorAdvance
) {
    init {
        require(updates.size == cursorAdvance.consumedNoteCount) {
            "One update entry must be retained for each consumed Note."
        }
        require(updates.map { it.noteIndex } == cursorAdvance.consumedNoteIndices.toList()) {
            "Update Note indices must match the consumed cursor range in order."
        }
    }
}

/**
 * Builds a read-only plan for applying selected G2PA syllable/phoneme pairs.
 *
 * The recovered Japanese manager:
 * - compares each segment syllable with the current Note lyric;
 * - updates the lyric only when different;
 * - blocks phoneme writes when the Note's +0x110 gate is set;
 * - otherwise skips a phoneme write only when the text is already equal,
 *   the Note phoneme-validity flag is true, and the Note language ID matches
 *   the manager language ID;
 * - consumes one Note cursor position for every processed inner-array item.
 *
 * This class does not infer phone timing, split phoneme text, choose an outer
 * candidate, or modify the supplied Note snapshots.
 */
object G2paSyllableSegArrayPlanner {
    fun plan(
        selectedSegments: G2paSyllableSegArray,
        notes: List<G2paNoteSnapshot>,
        startNoteIndex: Int,
        managerLanguageId: Int
    ): G2paSyllableSegArrayApplicationPlan {
        require(startNoteIndex in 0..notes.size) {
            "Start Note index must identify a Note or the end cursor."
        }
        require(selectedSegments.size <= notes.size - startNoteIndex) {
            "The selected G2PA segment array extends beyond the available Note list."
        }

        val updates = selectedSegments.segments.mapIndexed { segmentIndex, segment ->
            val noteIndex = startNoteIndex + segmentIndex
            val current = notes[noteIndex]
            val shouldSetPhonemes = !current.phonemeWriteBlocked &&
                (
                    current.phonemes != segment.phonemes ||
                        !current.phonemesValid ||
                        current.languageId != managerLanguageId
                    )

            G2paNoteUpdate(
                noteIndex = noteIndex,
                syllable = segment.syllable,
                phonemes = segment.phonemes,
                setLyric = current.lyric != segment.syllable,
                setPhonemes = shouldSetPhonemes
            )
        }

        return G2paSyllableSegArrayApplicationPlan(
            updates = updates,
            cursorAdvance = G2paNoteCursorAdvance(
                startNoteIndex = startNoteIndex,
                consumedNoteCount = selectedSegments.size,
                noteCount = notes.size
            )
        )
    }
}
