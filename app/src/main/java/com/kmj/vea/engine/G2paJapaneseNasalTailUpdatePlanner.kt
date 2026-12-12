package com.kmj.vea.engine

/**
 * Selects which Japanese G2PA tail rule should be planned.
 *
 * The VSM mode byte selects contextual look-ahead when it is zero and the
 * fixed N\u005c phoneme path when it is nonzero.
 */
enum class G2paJapaneseNasalTailMode {
    CONTEXTUAL_NEXT_NOTE,
    FIXED_NASAL;

    companion object {
        /**
         * Maps the unsigned one-byte value returned by VSM's
         * G2PAMidiPart adapter (+0x20) to the Japanese manager tail mode.
         *
         * The Japanese manager branches on mode == 0 for contextual
         * next-Note lookup and on any nonzero value for the fixed N\\ path.
         * The VSM adapter returns 1 when it cannot resolve the track context,
         * so that fallback must remain on the nonzero/fixed path.
         */
        fun fromVsmContextMode(rawMode: Int): G2paJapaneseNasalTailMode {
            require(rawMode in 0..0xFF) {
                "VSM context mode must be an unsigned byte."
            }
            return if (rawMode == 0) {
                CONTEXTUAL_NEXT_NOTE
            } else {
                FIXED_NASAL
            }
        }
    }
}

object G2paJapaneseNasalTailWriteContract {
    /** G2PAManager_JPN passes a byte value of 1 to the VSM Note setter. */
    const val PHONEMES_VALID: Boolean = true

    /** FUN_180133550 appends this option word before calling FUN_180139420. */
    const val NATIVE_OPTION_FLAGS: Int = 0x0F

    /**
     * FUN_180133550 appends this 16-bit mode before calling FUN_180139420.
     * Bits 0x02/0x04/0x20 make FUN_18013C0F0 clear first, last, and all
     * stored Note +0xE8 edited phoneme-position entries with undo support.
     */
    const val NATIVE_MODE: Int = 0x26
}

/**
 * One exact VSM Note write requested by the Japanese G2PA tail pass.
 *
 * The metadata fields mirror the arguments passed by the native Japanese
 * manager and its G2PANote adapter, not just the displayed phoneme string.
 */
data class G2paJapaneseNasalTailUpdate(
    val cursorIndex: Int,
    val phonemes: String,
    val phonemesValid: Boolean,
    val languageId: Int,
    val nativeOptionFlags: Int,
    val nativeMode: Int
) {
    init {
        require(cursorIndex >= 0)
    }
}

/**
 * Read-only list of phoneme writes requested by the Japanese G2PA tail pass.
 * Notes that are not nasal aliases, are blocked, or already have matching
 * valid phonemes and the manager language ID are intentionally omitted.
 * A current Note with a different language ID is rewritten to the manager ID,
 * matching the native Japanese G2PA setter path.
 */
data class G2paJapaneseNasalTailUpdatePlan(
    val range: G2paJapaneseNasalTailRange,
    val updates: List<G2paJapaneseNasalTailUpdate>
) {
    init {
        require(updates.all { it.cursorIndex in range.cursorIndices }) {
            "Every tail update must target a Note inside the exclusive tail range."
        }
        require(updates.map { it.cursorIndex } == updates.map { it.cursorIndex }.distinct().sorted()) {
            "Tail updates must be unique and ordered by cursor index."
        }
    }
}

/**
 * Recreates the Japanese manager's post-segment phoneme write decisions.
 *
 * `managerLanguageId` is retained as the native 32-bit ID. VSM's candidate
 * language getter and G2PANote +0xCC getter both expose 32-bit values; the
 * numeric Japanese ID itself remains unresolved.
 *
 * This is a pure planner: it does not call the native G2PA setter or mutate
 * Note snapshots. It models both tail helpers after the caller has produced
 * the correct exclusive cursor range.
 */
object G2paJapaneseNasalTailUpdatePlanner {
    /**
     * Plans the same tail pass from the owning track voice-bank context.
     *
     * VSM resolves the VoiceBank by active MidiTrack voiceBankID and derives
     * the mode from its signed major-version component. The Megpoid installer
     * exposes a provider backed by the SHA-256-verified V7 manifest; other
     * bank IDs remain unresolved until their metadata readers are added.
     * Missing track/provider/entry follows VSM adapter fallback byte 1.
     */
    fun plan(
        cursorNotes: List<G2paNoteSnapshot>,
        range: G2paJapaneseNasalTailRange,
        managerLanguageId: Int,
        voiceBankId: String?,
        versionProvider: G2paJapaneseVoiceBankVersionProvider?
    ): G2paJapaneseNasalTailUpdatePlan = plan(
        cursorNotes = cursorNotes,
        range = range,
        managerLanguageId = managerLanguageId,
        mode = G2paJapaneseNasalTailModeResolver.resolve(voiceBankId, versionProvider)
    )

    fun plan(
        cursorNotes: List<G2paNoteSnapshot>,
        range: G2paJapaneseNasalTailRange,
        managerLanguageId: Int,
        mode: G2paJapaneseNasalTailMode
    ): G2paJapaneseNasalTailUpdatePlan {
        require(range.endExclusive <= cursorNotes.size) {
            "Tail range must fit inside the supplied same-key cursor chain."
        }

        val updates = range.cursorIndices.mapNotNull { cursorIndex ->
            val current = cursorNotes[cursorIndex]
            if (!G2paJapaneseNasalContextResolver.isNasalCarrierLyric(current.lyric)) {
                return@mapNotNull null
            }
            if (current.phonemeWriteBlocked) return@mapNotNull null

            val targetPhonemes = when (mode) {
                G2paJapaneseNasalTailMode.CONTEXTUAL_NEXT_NOTE ->
                    G2paJapaneseNasalContextResolver.resolveNextNote(
                        nextNote = cursorNotes.getOrNull(cursorIndex + 1),
                        managerLanguageId = managerLanguageId
                    )
                G2paJapaneseNasalTailMode.FIXED_NASAL -> G2paJapanesePhonemeSymbols.NASAL_FIXED
            }

            val alreadyMatches = current.phonemes == targetPhonemes &&
                current.phonemesValid &&
                current.languageId == managerLanguageId
            if (alreadyMatches) {
                null
            } else {
                G2paJapaneseNasalTailUpdate(
                    cursorIndex = cursorIndex,
                    phonemes = targetPhonemes,
                    phonemesValid = G2paJapaneseNasalTailWriteContract.PHONEMES_VALID,
                    languageId = managerLanguageId,
                    nativeOptionFlags = G2paJapaneseNasalTailWriteContract.NATIVE_OPTION_FLAGS,
                    nativeMode = G2paJapaneseNasalTailWriteContract.NATIVE_MODE
                )
            }
        }

        return G2paJapaneseNasalTailUpdatePlan(
            range = range,
            updates = updates
        )
    }
}
