package com.kmj.vea.engine

/**
 * Supplies the VDM VoiceBank version major associated with a track voiceBankID.
 *
 * Return null when the bank ID cannot be resolved. A present VoiceBank may
 * legitimately report -1 while its version metadata is uninitialized.
 */
fun interface G2paJapaneseVoiceBankVersionProvider {
    fun findVersionMajor(voiceBankId: String): Int?
}

/**
 * Resolves the Japanese G2PA tail mode using the active track voiceBankID.
 *
 * VSM looks up the VoiceBank by ID, then calls VDM VoiceBank slot +0x100.
 * That slot returns 1 when the signed major-version component is >= 6,
 * otherwise 0. A failed manager or bank lookup uses VSM's fallback byte 1.
 * An empty but non-null ID is passed to the provider as-is.
 */
object G2paJapaneseNasalTailModeResolver {
    const val VSM_MISSING_CONTEXT_FALLBACK: Int = 1

    /**
     * Recreates VDM5::VoiceBank vtable slot +0x100.
     *
     * VoiceBank slot +0x20 exposes the version tuple at +0x30/+0x34/+0x38.
     * Slot +0x100 compares the signed 32-bit major component at +0x30
     * against six and returns the result as a one-byte boolean.
     */
    /** VDM's public VDM_VoiceBank_isAi export calls VoiceBank slot +0x100. */
    fun isAiVoiceBankFromVdmMajorVersion(majorVersion: Int): Boolean =
        majorVersion >= 6

    /** Converts the public isAi result to the byte VSM consumes. */
    fun rawModeByteFromVdmVoiceBankMajorVersion(majorVersion: Int): Int =
        if (isAiVoiceBankFromVdmMajorVersion(majorVersion)) 1 else 0

    fun resolve(
        voiceBankId: String?,
        provider: G2paJapaneseVoiceBankVersionProvider?
    ): G2paJapaneseNasalTailMode {
        val rawMode = if (voiceBankId == null || provider == null) {
            VSM_MISSING_CONTEXT_FALLBACK
        } else {
            provider.findVersionMajor(voiceBankId)?.let(
                ::rawModeByteFromVdmVoiceBankMajorVersion
            ) ?: VSM_MISSING_CONTEXT_FALLBACK
        }
        return G2paJapaneseNasalTailMode.fromVsmContextMode(rawMode)
    }
}
