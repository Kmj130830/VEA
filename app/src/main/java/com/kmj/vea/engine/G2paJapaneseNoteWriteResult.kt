package com.kmj.vea.engine

/**
 * Which Note field setter produced a native Note +0x10 result code.
 */
enum class G2paJapaneseNoteWriteField {
    LYRIC,
    PHONEMES
}

/**
 * Known failure causes observed for the Japanese phoneme setter path.
 *
 * Other nonzero return codes remain available as raw values and are not
 * assigned invented meanings.
 */
enum class G2paJapanesePhonemeWriteFailure {
    NOTE_WRITE_BLOCKED,
    NULL_PHONEME_STRING,
    EMPTY_NORMALIZED_PHONEMES
}

enum class G2paJapaneseNoteWriteResultOrigin {
    LOCAL_STATE_APPLICATION,
    VSM_NATIVE_READBACK
}

/**
 * Portable readback or app-side result of a Note setter operation.

 * VSM Native write result lives at Note +0x10. Local state application
 * derives the same known result codes but is not a native readback.
 *
 * Both recovered Note setter adapters store their helper's integer return
 * code at Note +0x10 and return success only when it is zero. The phoneme
 * setter additionally stores 9 when the Note +0x110 write gate rejects it.
 */
data class G2paJapaneseNoteWriteResult(
    val noteId: String,
    val stage: G2paJapaneseNoteWriteRequest.Stage,
    val writeField: G2paJapaneseNoteWriteField,
    val nativeReturnCode: Int,
    val origin: G2paJapaneseNoteWriteResultOrigin = G2paJapaneseNoteWriteResultOrigin.VSM_NATIVE_READBACK
) {
    init {
        require(noteId.isNotBlank())
    }

    val succeeded: Boolean
        get() = nativeReturnCode == 0

    val knownPhonemeFailure: G2paJapanesePhonemeWriteFailure?
        get() {
            if (succeeded || writeField != G2paJapaneseNoteWriteField.PHONEMES) return null
            return when (nativeReturnCode) {
                9 -> G2paJapanesePhonemeWriteFailure.NOTE_WRITE_BLOCKED
                2 -> G2paJapanesePhonemeWriteFailure.NULL_PHONEME_STRING
                0x36 -> G2paJapanesePhonemeWriteFailure.EMPTY_NORMALIZED_PHONEMES
                else -> null
            }
        }
}
