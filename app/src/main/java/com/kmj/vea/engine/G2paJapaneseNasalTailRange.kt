package com.kmj.vea.engine

/**
 * Exclusive cursor interval passed to the Japanese G2PA post-segment pass.
 *
 * The native setSyllableSegArray implementation starts the tail pass at
 * the previous same-key Note of the input cursor (or the input cursor itself
 * when there is no previous Note). Its end is the cursor left after the
 * per-segment loop and is excluded by the tail helper.
 */
data class G2paJapaneseNasalTailRange(
    val startInclusive: Int,
    val endExclusive: Int
) {
    init {
        require(startInclusive >= 0)
        require(endExclusive >= startInclusive)
    }

    val cursorIndices: IntRange
        get() = startInclusive until endExclusive

    val isEmpty: Boolean
        get() = startInclusive == endExclusive
}

/**
 * Reconstructs the cursor interval supplied to FUN_180003660 / FUN_180003770.
 *
 * cursorNoteCount is the size of the supplied same-key cursor chain.
 * startCursorIndex identifies the incoming cursor, and consumedNoteCount
 * is the number of Notes consumed by the preceding SyllableSegArray loop.
 * If that loop reaches the end of the chain, endExclusive is the chain
 * length (the native null cursor).
 *
 * A start cursor equal to the chain length is represented as an empty
 * range; a live native cursor is expected to identify an actual Note.
 */
object G2paJapaneseNasalTailRangePlanner {
    fun plan(
        cursorNoteCount: Int,
        startCursorIndex: Int,
        consumedNoteCount: Int
    ): G2paJapaneseNasalTailRange {
        require(cursorNoteCount >= 0) {
            "Cursor Note count cannot be negative."
        }
        require(startCursorIndex in 0..cursorNoteCount) {
            "Start cursor must be within the cursor chain or at its end."
        }
        require(consumedNoteCount in 0..(cursorNoteCount - startCursorIndex)) {
            "Consumed Note count cannot advance past the cursor chain."
        }

        if (startCursorIndex == cursorNoteCount) {
            return G2paJapaneseNasalTailRange(
                startInclusive = cursorNoteCount,
                endExclusive = cursorNoteCount
            )
        }

        val previousOrStart = maxOf(0, startCursorIndex - 1)
        return G2paJapaneseNasalTailRange(
            startInclusive = previousOrStart,
            endExclusive = startCursorIndex + consumedNoteCount
        )
    }
}
