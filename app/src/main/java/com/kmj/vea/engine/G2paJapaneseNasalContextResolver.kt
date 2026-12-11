package com.kmj.vea.engine

import java.util.Locale

/**
 * Resolves the Japanese G2PA nasal phoneme selected from the following
 * same-key Note's lyric.
 *
 * The six ordered key groups and their output strings are recovered from
 * G2PAManager_JPN.dll's FUN_180003770 lookup table. The caller is responsible
 * for applying the native language/rest filtering before passing the next
 * lyric here. A null or unmatched lyric follows the native fallback "n".
 *
 * This is only the context lookup. It does not decide whether the current
 * lyric is a nasal alias, whether phoneme writes are blocked, or whether the
 * manager's context mode is enabled.
 */
object G2paJapaneseNasalContextResolver {
    private val nasalCarrierAliases = setOf("ん", "ン", "nn", "n", "m")

    /**
     * Matches the exact current-lyric aliases accepted by Japanese
     * G2PAManager_JPN.dll's FUN_1800034f0 after its towlower pass.
     */
    fun isNasalCarrierLyric(lyric: String): Boolean =
        lyric.lowercase(Locale.ROOT) in nasalCarrierAliases

    private data class ContextGroup(
        val lyrics: Set<String>,
        val phonemes: String
    )

    private val contextGroups = listOf(
        ContextGroup(
            lyrics = setOf(
                "あ", "い", "う", "え", "お",
                "さ", "し", "す", "せ", "そ",
                "は", "ひ", "ふ", "へ", "ほ",
                "わ", "や", "ゆ", "よ", "を", "ゐ", "ゑ",
                "ア", "イ", "ウ", "エ", "オ",
                "サ", "シ", "ス", "セ", "ソ",
                "ハ", "ヒ", "フ", "ヘ", "ホ",
                "ワ", "ヤ", "ユ", "ヨ", "ヲ", "ヰ", "ヱ",
                "a", "i", "u", "e", "o",
                "sa", "shi", "su", "se", "so", "si",
                "sha", "shu", "she", "sho",
                "ha", "hi", "fu", "he", "ho",
                "hya", "hyu", "hye", "hyo",
                "wa", "wi", "wu", "we", "wo",
                "ya", "yu", "ye", "yo",
                "ー", "−", "-"
            ),
            phonemes = "N\\"
        ),
        ContextGroup(
            lyrics = setOf(
                "き", "ぎ", "キ", "ギ",
                "kya", "ki", "kyu", "kye", "kyo",
                "gya", "gi", "gyu", "gye", "gyo"
            ),
            phonemes = "N'"
        ),
        ContextGroup(
            lyrics = setOf(
                "か", "く", "け", "こ", "が", "ぐ", "げ", "ご",
                "カ", "ク", "ケ", "コ", "ガ", "グ", "ゲ", "ゴ",
                "ka", "ku", "ke", "ko", "ga", "gu", "ge", "go"
            ),
            phonemes = "N"
        ),
        ContextGroup(
            lyrics = setOf(
                "み", "び", "ぴ", "ミ", "ビ", "ピ",
                "mya", "mi", "myu", "mye", "myo",
                "bya", "bi", "byu", "bye", "byo",
                "pya", "pi", "pyu", "pye", "pyo"
            ),
            phonemes = "m'"
        ),
        ContextGroup(
            lyrics = setOf(
                "ま", "む", "め", "も",
                "ば", "ぶ", "べ", "ぼ",
                "ぱ", "ぷ", "ぺ", "ぽ",
                "マ", "ム", "メ", "モ",
                "バ", "ブ", "ベ", "ボ",
                "パ", "プ", "ペ", "ポ",
                "ma", "mu", "me", "mo",
                "ba", "bu", "be", "bo",
                "pa", "pu", "pe", "po"
            ),
            phonemes = "m"
        ),
        ContextGroup(
            lyrics = setOf(
                "に", "ニ",
                "nya", "ni", "nyu", "nye", "nyo"
            ),
            phonemes = G2paJapanesePhonemeSymbols.NASAL_BEFORE_NI_SERIES
        )
    )

    /**
     * Mirrors FUN_180003770's next-cursor language filter before context lookup.
     * A same-language Note contributes its lyric. A foreign-language Note
     * contributes only the exact rest marker "-"; every other foreign lyric
     * and a missing next Note produce the empty-context fallback "n".
     */
    fun resolveNextNote(
        nextNote: G2paNoteSnapshot?,
        managerLanguageId: Int
    ): String {
        val nextLyric = nextNote?.takeIf {
            it.languageId == managerLanguageId || it.lyric == "-"
        }?.lyric
        return resolve(nextLyric)
    }

    /**
     * Returns the first matching group's phoneme string, or "n" when no
     * following lyric is available or appears in any recovered key group.
     */
    fun resolve(nextCursorLyric: String?): String {
        val candidate = nextCursorLyric?.lowercase(Locale.ROOT).orEmpty()
        return contextGroups.firstOrNull { candidate in it.lyrics }?.phonemes
            ?: G2paJapanesePhonemeSymbols.NASAL_CONTEXT_FALLBACK
    }
}
