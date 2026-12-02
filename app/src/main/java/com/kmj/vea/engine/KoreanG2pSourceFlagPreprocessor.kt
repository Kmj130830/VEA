package com.kmj.vea.engine

/**
 * Intermediate UTF-16 state created by the recoverable, non-contextual
 * portion of G2PAManager_KOR FUN_180007390.
 *
 * Native keeps two independent byte planes:
 * - markerFlags (+0x18): consumed by FUN_180007f80 for marked hyphen output;
 * - sourceFlags (+0x20): consumed by FUN_180008730 to gate adjacent-syllable
 *   rewrites.
 *
 * The arrays are compacted together with [text], so every flag index still
 * refers to the same UTF-16 code unit after period/space normalization.
 */
data class KoreanG2pPreprocessingState(
    val text: String,
    val markerFlags: IntArray,
    val sourceFlags: IntArray,
    val unresolvedRules: List<String>,
    val replacedCharacters: List<Char>
) {
    init {
        require(markerFlags.size == text.length)
        require(sourceFlags.size == text.length)
        require(markerFlags.all { it in 0..255 } && sourceFlags.all { it in 0..255 })
    }

    val hasUnresolvedRules: Boolean get() = unresolvedRules.isNotEmpty()
}

/**
 * Conservative implementation of the deterministic part of FUN_180007390.
 *
 * It reproduces the separately stored marker/source flags, slash-to-filler
 * handling, invalid-character filler substitution, period-to-word-space
 * conversion and duplicate/edge-space compaction. The native hyphen-run
 * syllable transfer and the medial-0x0c context rewrite remain explicitly
 * reported instead of being approximated.
 */
object KoreanG2pSourceFlagPreprocessor {
    private const val HANGUL_FIRST = 0xAC00
    private const val HANGUL_LAST = 0xD7A3
    private const val HANGUL_FILLER = '아'

    fun process(input: String): KoreanG2pPreprocessingState {
        if (input.isEmpty()) {
            return KoreanG2pPreprocessingState(
                text = "",
                markerFlags = IntArray(0),
                sourceFlags = IntArray(0),
                unresolvedRules = emptyList(),
                replacedCharacters = emptyList()
            )
        }

        val working = input.toCharArray()
        val marker = IntArray(working.size)
        val source = IntArray(working.size)
        val unresolved = linkedSetOf<String>()
        val replaced = linkedSetOf<Char>()

        for (index in working.indices) {
            val character = working[index]
            when {
                character == '/' -> {
                    working[index] = HANGUL_FILLER
                    source[index] = 1
                    replaced += character
                }
                character == '-' -> {
                    marker[index] = 1
                    // Native may move a coda to the following syllable or
                    // replace a run according to adjacent syllable IDs.
                    unresolved += "FUN_180007390 hyphen-run syllable transfer"
                }
                character == '.' -> working[index] = ' '
                character == ' ' -> Unit
                character.code in HANGUL_FIRST..HANGUL_LAST -> {
                    val code = KoreanHangulPhoneMapper.internalSyllableCode(character)
                    if (code != null) {
                        val initial = (code ushr 10) and 0x1f
                        val medial = (code ushr 5) and 0x1f
                        if (initial != 0x0d && initial != 7 && medial == 0x0c) {
                            // The native routine rewrites this syllable via
                            // FUN_180008660. Keep the input intact until that
                            // table-driven context transform is ported.
                            unresolved += "FUN_180007390 medial-0x0c syllable rewrite"
                        }
                    }
                }
                else -> {
                    // The native validation pass replaces unsupported
                    // code units with filler and records sourceFlags[i] = 1.
                    working[index] = HANGUL_FILLER
                    source[index] = 1
                    replaced += character
                }
            }
        }

        val text = StringBuilder(working.size)
        val markerOut = ArrayList<Int>(working.size)
        val sourceOut = ArrayList<Int>(working.size)
        var previousWasSpace = true

        for (index in working.indices) {
            val character = working[index]
            if (character == ' ') {
                if (previousWasSpace) continue
                text.append(character)
                markerOut += marker[index]
                sourceOut += source[index]
                previousWasSpace = true
            } else {
                text.append(character)
                markerOut += marker[index]
                sourceOut += source[index]
                previousWasSpace = false
            }
        }

        if (text.isNotEmpty() && text.last() == ' ') {
            text.setLength(text.length - 1)
            markerOut.removeAt(markerOut.lastIndex)
            sourceOut.removeAt(sourceOut.lastIndex)
        }

        return KoreanG2pPreprocessingState(
            text = text.toString(),
            markerFlags = markerOut.toIntArray(),
            sourceFlags = sourceOut.toIntArray(),
            unresolvedRules = unresolved.toList(),
            replacedCharacters = replaced.toList()
        )
    }
}
