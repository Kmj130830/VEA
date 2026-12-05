package com.kmj.vea.engine

import org.json.JSONObject

/**
 * Numeric VDM VoiceBank version tuple recovered from the nested Version object.
 *
 * The native VDM loader stores Major, Minor and Revision at VoiceBank
 * offsets +0x30, +0x34 and +0x38 respectively.
 */
data class VdmVoiceBankVersion(
    val major: Int,
    val minor: Int,
    val revision: Int
) {
    init {
        require(major >= 0 && minor >= 0 && revision >= 0) {
            "VDM voicebank version components must be non-negative."
        }
    }
}

/**
 * Reads only the structured VDM version object. It deliberately does not
 * interpret a display/catalog string such as "7.0.0" as native metadata.
 *
 * Missing, negative, fractional, string-valued or out-of-range components
 * return null so callers can preserve VSM's missing-context fallback.
 */
/**
 * Adapts a bank-ID-to-metadata lookup to the G2PA version-provider interface.
 *
 * The caller owns the bank ID to metadata-file mapping. This class only
 * extracts VDM's nested numeric Version.Major; it does not guess from the
 * display name or from the editor catalog's version label.
 */
class JsonVdmVoiceBankVersionProvider(
    private val metadataJsonForVoiceBankId: (String) -> String?
) : G2paJapaneseVoiceBankVersionProvider {
    override fun findVersionMajor(voiceBankId: String): Int? =
        metadataJsonForVoiceBankId(voiceBankId)
            ?.let(VdmVoiceBankVersionMetadataReader::parse)
            ?.major
}

object VdmVoiceBankVersionMetadataReader {
    fun parse(json: String): VdmVoiceBankVersion? =
        runCatching { read(JSONObject(json)) }.getOrNull()

    fun read(metadata: JSONObject): VdmVoiceBankVersion? {
        val version = metadata.optJSONObject("Version") ?: return null
        val major = version.optNonNegativeInt("Major") ?: return null
        val minor = version.optNonNegativeInt("Minor") ?: return null
        val revision = version.optNonNegativeInt("Revision") ?: return null
        return VdmVoiceBankVersion(major, minor, revision)
    }

    private fun JSONObject.optNonNegativeInt(key: String): Int? {
        val value = opt(key) ?: return null
        val integer = when (value) {
            is Byte -> value.toLong()
            is Short -> value.toLong()
            is Int -> value.toLong()
            is Long -> value
            is Float -> {
                if (!value.isFinite() || value % 1f != 0f) return null
                value.toLong()
            }
            is Double -> {
                if (!value.isFinite() || value % 1.0 != 0.0) return null
                value.toLong()
            }
            else -> return null
        }
        if (integer !in 0L..Int.MAX_VALUE.toLong()) return null
        return integer.toInt()
    }
}
