package com.kmj.vea.engine

/**
 * Lossless app-side view of the fields exposed through the recovered
 * G2PA5::IG2PANote adapter.
 *
 * The VSM adapter exposes a lyric string, a phoneme string, a phoneme-write
 * block flag, a phoneme-validity flag, and a language ID. This value
 * deliberately carries no Note pointer, timing, or renderer-event semantics.
 */
data class G2paNoteSnapshot(
    val lyric: String,
    val phonemes: String,
    val phonemeWriteBlocked: Boolean,
    val phonemesValid: Boolean,
    val languageId: Int
)
