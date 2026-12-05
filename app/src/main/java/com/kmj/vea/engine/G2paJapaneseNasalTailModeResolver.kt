package com.kmj.vea.engine

/**
 * Supplies the VSM context-mode byte associated with a track voiceBankID.
 *
 * The lookup remains injectable until the native voice-bank settings table
 * and its portable source are identified. Return null when the ID has no
 * matching context entry.
 */
fun interface G2paJapaneseVoiceBankModeProvider {
    fun findContextModeByte(voiceBankId: String): Int?
}

/**
 * Resolves the Japanese G2PA tail mode using the active track voiceBankID.
 *
 * Native FUN_180120800 uses the current MidiTrack voiceBankID as the lookup
 * key and returns byte 1 if the service, provider or bank entry is missing.
 * Byte 0 selects contextual next-Note lookup; any nonzero byte selects the
 * fixed N\\ path. An empty but non-null ID is passed to the provider as-is.
 */
object G2paJapaneseNasalTailModeResolver {
    const val VSM_MISSING_CONTEXT_FALLBACK: Int = 1

    /**
     * Recreates VDM5::VoiceBank vtable slot +0x100.
     *
     * The recovered implementation performs a signed comparison of the
     * 32-bit field at VoiceBank +0x30 against 6 and returns that predicate
     * as a one-byte boolean. The field's semantic name is not yet known.
     */
    fun rawModeByteFromVdmVoiceBankField30(field30: Int): Int =
        if (field30 >= 6) 1 else 0

    fun resolve(
        voiceBankId: String?,
        provider: G2paJapaneseVoiceBankModeProvider?
    ): G2paJapaneseNasalTailMode {
        val rawMode = if (voiceBankId == null || provider == null) {
            VSM_MISSING_CONTEXT_FALLBACK
        } else {
            provider.findContextModeByte(voiceBankId) ?: VSM_MISSING_CONTEXT_FALLBACK
        }
        return G2paJapaneseNasalTailMode.fromVsmContextMode(rawMode)
    }
}
