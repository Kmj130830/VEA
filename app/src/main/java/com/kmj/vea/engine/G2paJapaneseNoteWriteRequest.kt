package com.kmj.vea.engine

/**
 * Proven Japanese G2PA Note phoneme-setter arguments for one requested write.
 *
 * The write payload mirrors IG2PANote +0x40 -> FUN_180133550 ->
 * FUN_180139420. It is data for a later platform/runtime adapter, not a
 * callable VSM pointer or an assertion that the write has already happened.
 */
data class G2paJapanesePhonemeWriteRequest(
    val phonemes: String,
    val phonemesValid: Boolean,
    val languageId: Int,
    val nativeOptionFlags: Int,
    val nativeMode: Int
) {
    init {
        require(languageId in 0..0x7F) {
            "VSM phoneme setter language ID must be an unsigned 7-bit value."
        }
        require(nativeOptionFlags >= 0) {
            "Native option flags must be represented by a non-negative 32-bit value."
        }
        require(nativeMode in 0..0xFFFF) {
            "Native phoneme setter mode must fit an unsigned 16-bit value."
        }
    }

    /** Mode bit 0x02 removes the first edited phoneme-position override. */
    val resetsFirstEditedPhonemePosition: Boolean
        get() = nativeMode and 0x02 != 0

    /** Mode bit 0x04 removes the last edited phoneme-position override. */
    val resetsLastEditedPhonemePosition: Boolean
        get() = nativeMode and 0x04 != 0

    /** Mode bit 0x20 walks and removes all stored edited-position overrides. */
    val resetsAllEditedPhonemePositions: Boolean
        get() = nativeMode and 0x20 != 0
}

/**
 * Recovered options passed by IG2PANote +0x38 -> FUN_180133520 to
 * FUN_1801391C0 when a Japanese G2PA segment changes the Note lyric.
 */
data class G2paJapaneseLyricWriteRequest(
    val lyric: String,
    val nativeOptionFlags: Int
) {
    init {
        require(nativeOptionFlags >= 0)
    }
}

object G2paJapaneseLyricWriteContract {
    /** FUN_180133520 supplies option word 0x0F to FUN_1801391C0. */
    const val NATIVE_OPTION_FLAGS: Int = 0x0F
}

/**
 * One ordered Note mutation request within the Japanese G2PA operation.
 *
 * A segment update can request a lyric write, then a phoneme write. A tail
 * update requests only a phoneme write. Keeping the stage and Note identity
 * explicit preserves native operation ordering when a Note is touched by
 * both stages.
 */
data class G2paJapaneseNoteWriteRequest(
    val noteId: String,
    val stage: Stage,
    val lyricWrite: G2paJapaneseLyricWriteRequest? = null,
    val phonemeWrite: G2paJapanesePhonemeWriteRequest? = null
) {
    enum class Stage {
        SEGMENT_APPLICATION,
        NASAL_TAIL
    }

    init {
        require(noteId.isNotBlank())
        require(lyricWrite != null || phonemeWrite != null) {
            "A Note write request must contain at least one field operation."
        }
        require(stage != Stage.NASAL_TAIL || lyricWrite == null) {
            "The Japanese nasal-tail stage only writes phonemes."
        }
    }
}

/**
 * Portable ordered description of the known Japanese G2PA Note writes.
 *
 * Segment requests are always ordered before nasal-tail requests. These are
 * not native handles and do not execute setters; an eventual Android
 * implementation must supply a real portable G2P backend and verify its
 * readback against the recovered VSM contract.
 */
data class G2paJapaneseNoteWriteBatch(
    val partId: String,
    val positionTick: Long,
    val candidateIndex: Int,
    val languageId: Int,
    val nextCursorNoteId: String?,
    val segmentWrites: List<G2paJapaneseNoteWriteRequest>,
    val nasalTailWrites: List<G2paJapaneseNoteWriteRequest>
) {
    init {
        require(partId.isNotBlank())
        require(positionTick in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
        require(candidateIndex >= 0)
        require(languageId in 0..0x7F)
        require(segmentWrites.all {
            it.stage == G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION
        })
        require(nasalTailWrites.all {
            it.stage == G2paJapaneseNoteWriteRequest.Stage.NASAL_TAIL
        })
    }

    val orderedWrites: List<G2paJapaneseNoteWriteRequest>
        get() = segmentWrites + nasalTailWrites
}

/**
 * Materializes the Japanese G2PA plan as a setter request batch.
 *
 * Recovered segment setter order is lyric-if-changed, followed by the
 * phoneme setter when its write gate and equality/validity/language checks
 * require it. The Japanese tail pass follows segment application and uses
 * its own explicit native arguments.
 */
object G2paJapaneseNoteWriteRequestBuilder {
    fun build(plan: G2paJapaneseSyllableProcessingPlan): G2paJapaneseNoteWriteBatch {
        require(plan.segmentApplication.requiresLanguageManagerTailProcessing) {
            "Japanese segment application must retain its language-manager tail stage."
        }

        val segmentWrites = plan.segmentApplication.updates.mapNotNull { bound ->
            val update = bound.update
            val phonemeWrite = if (update.setPhonemes) {
                G2paJapanesePhonemeWriteRequest(
                    phonemes = update.phonemes,
                    phonemesValid = G2paJapaneseNasalTailWriteContract.PHONEMES_VALID,
                    languageId = plan.languageId,
                    nativeOptionFlags = G2paJapaneseNasalTailWriteContract.NATIVE_OPTION_FLAGS,
                    nativeMode = G2paJapaneseNasalTailWriteContract.NATIVE_MODE
                )
            } else {
                null
            }
            if (!update.setLyric && phonemeWrite == null) {
                null
            } else {
                G2paJapaneseNoteWriteRequest(
                    noteId = bound.noteId,
                    stage = G2paJapaneseNoteWriteRequest.Stage.SEGMENT_APPLICATION,
                    lyricWrite = update.syllable.takeIf { update.setLyric }?.let { lyric ->
                        G2paJapaneseLyricWriteRequest(
                            lyric = lyric,
                            nativeOptionFlags = G2paJapaneseLyricWriteContract.NATIVE_OPTION_FLAGS
                        )
                    },
                    phonemeWrite = phonemeWrite
                )
            }
        }

        val tailWrites = plan.nasalTail.updates.map { bound ->
            val update = bound.update
            require(update.languageId == plan.languageId) {
                "Japanese nasal-tail write language must match the selected candidate."
            }
            G2paJapaneseNoteWriteRequest(
                noteId = bound.noteId,
                stage = G2paJapaneseNoteWriteRequest.Stage.NASAL_TAIL,
                phonemeWrite = G2paJapanesePhonemeWriteRequest(
                    phonemes = update.phonemes,
                    phonemesValid = update.phonemesValid,
                    languageId = update.languageId,
                    nativeOptionFlags = update.nativeOptionFlags,
                    nativeMode = update.nativeMode
                )
            )
        }

        return G2paJapaneseNoteWriteBatch(
            partId = plan.partId,
            positionTick = plan.positionTick,
            candidateIndex = plan.candidateIndex,
            languageId = plan.languageId,
            nextCursorNoteId = plan.nextCursorNoteId,
            segmentWrites = segmentWrites,
            nasalTailWrites = tailWrites
        )
    }
}
