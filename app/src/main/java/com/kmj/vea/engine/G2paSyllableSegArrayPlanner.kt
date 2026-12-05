package com.kmj.vea.engine

/**
 * One Note-targeted update derived from a selected G2PA SyllableSegArray.
 *
 * The Japanese G2PA manager consumes the inner array in order: segment i is
 * applied to the current IG2PANote cursor, then the cursor advances to the
 * next Note with the same internal grouping key at Note +0x2C. The supplied
 * cursorNotes list must contain only that cursor-reachable chain. The booleans
 * mirror the manager's observed conditional setters; this value does
 * not execute a native VSM setter.
 */
data class G2paNoteUpdate(
    val cursorIndex: Int,
    val syllable: String,
    val phonemes: String,
    val setLyric: Boolean,
    val setPhonemes: Boolean
) {
    init {
        require(cursorIndex >= 0) {
            "cursor index cannot be negative."
        }
    }
}

/**
 * A deterministic app-side plan for applying one inner G2PA syllable array.
 *
 * This planner models the per-item sequential Note mapping recovered in the
 * language manager. It deliberately accepts one SyllableSegArray and one
 * bounded cursor chain, not a full MidiPart Note list or the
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
        require(updates.map { it.cursorIndex } == cursorAdvance.consumedCursorIndices.toList()) {
            "Update cursor indices must match the consumed cursor range in order."
        }
    }
}

/**
 * Builds a read-only plan for applying selected G2PA syllable/phoneme pairs.
 *
 * The current field-update policy is recovered from the Japanese
 * `G2PAManager_JPN.dll` implementation of `setSyllableSegArray`.
 * Other language modules are separate implementations and must be checked
 * before reusing this exact policy for them.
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
        cursorNotes: List<G2paNoteSnapshot>,
        startCursorIndex: Int,
        managerLanguageId: Int
    ): G2paSyllableSegArrayApplicationPlan {
        require(startCursorIndex in 0..cursorNotes.size) {
            "Start cursor index must identify a Note or the end of the cursor chain."
        }
        require(selectedSegments.size <= cursorNotes.size - startCursorIndex) {
            "The selected G2PA segment array extends beyond the available cursor chain."
        }

        val updates = selectedSegments.segments.mapIndexed { segmentIndex, segment ->
            val cursorIndex = startCursorIndex + segmentIndex
            val current = cursorNotes[cursorIndex]
            val shouldSetPhonemes = !current.phonemeWriteBlocked &&
                (
                    current.phonemes != segment.phonemes ||
                        !current.phonemesValid ||
                        current.languageId != managerLanguageId
                    )

            G2paNoteUpdate(
                cursorIndex = cursorIndex,
                syllable = segment.syllable,
                phonemes = segment.phonemes,
                setLyric = current.lyric != segment.syllable,
                setPhonemes = shouldSetPhonemes
            )
        }

        return G2paSyllableSegArrayApplicationPlan(
            updates = updates,
            cursorAdvance = G2paNoteCursorAdvance(
                startCursorIndex = startCursorIndex,
                consumedNoteCount = selectedSegments.size,
                cursorNoteCount = cursorNotes.size
            )
        )
    }
}
