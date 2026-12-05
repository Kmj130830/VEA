package com.kmj.vea.engine

/**
 * One language-tagged choice exposed by VSM CandidateSyllableArray.
 *
 * Each candidate contains its own language ID and one ordered
 * SyllableSegArray. The segment items are the syllable/phoneme pairs that
 * can be applied through the language-specific Note cursor.
 */
data class G2paSyllableSegCandidate(
    val languageId: Int,
    val syllableSegArray: G2paSyllableSegArray
)

/**
 * App-side snapshot of VSM's indexed CandidateSyllableArray interface.
 *
 * The recovered interface exposes size, langID(index), and
 * syllableSegArray(index). Language ID therefore belongs to each candidate
 * entry, not to the candidate collection as a whole.
 */
data class G2paCandidateSyllableArray(
    val candidates: List<G2paSyllableSegCandidate>
) {
    val size: Int
        get() = candidates.size

    operator fun get(index: Int): G2paSyllableSegCandidate = candidates[index]

    fun syllableSegArray(index: Int): G2paSyllableSegArray =
        candidates[index].syllableSegArray
}
