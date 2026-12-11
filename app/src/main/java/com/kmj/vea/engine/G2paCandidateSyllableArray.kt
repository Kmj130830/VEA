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
 * A candidate selected by its original VSM CandidateSyllableArray index.
 *
 * Keeping the index and language ID beside the inner array avoids silently
 * flattening the indexed candidate collection into an untagged segment list.
 */
data class G2paSelectedSyllableSegCandidate(
    val candidateIndex: Int,
    val languageId: Int,
    val syllableSegArray: G2paSyllableSegArray
) {
    init {
        require(candidateIndex >= 0) { "Candidate index cannot be negative." }
    }
}

/**
 * App-side snapshot of VSM's indexed CandidateSyllableArray interface.
 *
 * The recovered interface exposes size, langID(index), and
 * syllableSegArray(index). Language ID therefore belongs to each candidate
 * entry, not to the candidate collection as a whole.
 *
 * The selection API is deliberately index-based. It does not invent an
 * automatic priority or fallback rule for choosing among candidates.
 */
data class G2paCandidateSyllableArray(
    val candidates: List<G2paSyllableSegCandidate>
) {
    val size: Int
        get() = candidates.size

    operator fun get(index: Int): G2paSyllableSegCandidate = candidates[index]

    fun syllableSegArray(index: Int): G2paSyllableSegArray =
        candidates[index].syllableSegArray

    fun select(index: Int): G2paSelectedSyllableSegCandidate {
        val candidate = candidates[index]
        return G2paSelectedSyllableSegCandidate(
            candidateIndex = index,
            languageId = candidate.languageId,
            syllableSegArray = candidate.syllableSegArray
        )
    }
}
