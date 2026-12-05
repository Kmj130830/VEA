package com.kmj.vea.engine

/**
 * One indexed item exposed by the G2PA SyllableSegArray interface.
 *
 * The recovered common G2PAManager wrapper creates a SyllableSegArray
 * container, appends two non-null string arguments, and exposes separate
 * indexed `syllable()` and `phonemes()` accessors. This app-owned value
 * preserves both strings exactly; it does not split the phoneme string,
 * infer timing, or claim that the segment is already a timed renderer phone.
 */
data class G2paSyllableSegment(
    val syllable: String,
    val phonemes: String
)

/**
 * App-owned snapshot of the common G2PA SyllableSegArray result.
 *
 * This is deliberately distinct from [VsmPhoneEvent]: G2PA syllable results
 * expose syllable/phoneme strings, while timed S5API renderer events require
 * separate note/phone intervals and additional native fields.
 */
data class G2paSyllableSegArray(
    val segments: List<G2paSyllableSegment>
) {
    val size: Int
        get() = segments.size

    operator fun get(index: Int): G2paSyllableSegment = segments[index]
}


/**
 * App-owned snapshot of the outer G2PA SyllableSegArrayArray result.
 *
 * Static analysis of the Japanese language manager shows an ordered outer
 * collection containing multiple SyllableSegArray instances. Each inner
 * array contains ordered (syllable, phonemes) string pairs. This model keeps
 * both levels intact and assigns no Note identity or timing semantics to
 * either index.
 */
data class G2paSyllableSegArrayArray(
    val arrays: List<G2paSyllableSegArray>
) {
    val size: Int
        get() = arrays.size

    operator fun get(index: Int): G2paSyllableSegArray = arrays[index]
}
