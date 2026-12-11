package com.kmj.vea.engine

/**
 * Exact Japanese G2PA phoneme strings recovered from the Vocaloid JPN
 * manager's post-nasal context table and fixed nasal helper.
 *
 * IMPORTANT: NASAL_FIXED contains U+005C REVERSE SOLIDUS. In Japanese
 * fonts that code point can be rendered with a yen-like glyph, but the
 * stored phoneme string must not contain U+00A5 YEN SIGN.
 */
object G2paJapanesePhonemeSymbols {
    /** Fixed AI-VoiceBank nasal output: ASCII N followed by U+005C. */
    const val NASAL_FIXED: String = "N\\"

    /** Context table group 0. */
    const val NASAL_BEFORE_VOWEL_OR_H_SERIES: String = "N\\"

    /** Context table group 1. */
    const val NASAL_BEFORE_KI_GI_SERIES: String = "N'"

    /** Context table group 2. */
    const val NASAL_BEFORE_K_G_SERIES: String = "N"

    /** Context table group 3. */
    const val NASAL_BEFORE_MI_BI_PI_SERIES: String = "m'"

    /** Context table group 4. */
    const val NASAL_BEFORE_M_B_P_SERIES: String = "m"

    /** Context table group 5. */
    const val NASAL_BEFORE_NI_SERIES: String = "J"

    /** Native context lookup fallback when no group matches. */
    const val NASAL_CONTEXT_FALLBACK: String = "n"

    fun isExactFixedNasal(value: String): Boolean =
        value == NASAL_FIXED && value.length == 2 && value[1].code == 0x005C
}
