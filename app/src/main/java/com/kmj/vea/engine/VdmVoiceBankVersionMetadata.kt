package com.kmj.vea.engine

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.math.BigDecimal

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

/**
 * Reads only the structured VDM version object. It deliberately does not
 * interpret a display/catalog string such as "7.0.0" as native metadata.
 *
 * Missing, negative, fractional, string-valued or out-of-range components
 * return null so callers can preserve VSM's missing-context fallback.
 *
 * Gson is already part of VEA's app dependencies; using it also keeps this
 * parser executable in plain JVM unit tests instead of relying on Android's
 * mocked org.json implementation.
 */
object VdmVoiceBankVersionMetadataReader {
    fun parse(json: String): VdmVoiceBankVersion? =
        runCatching {
            val root = JsonParser.parseString(json)
            if (root.isJsonObject) read(root.asJsonObject) else null
        }.getOrNull()

    fun read(metadata: JsonObject): VdmVoiceBankVersion? {
        val version = metadata.get("Version")
            ?.takeIf(JsonElement::isJsonObject)
            ?.asJsonObject
            ?: return null
        val major = version.get("Major").optNonNegativeInt() ?: return null
        val minor = version.get("Minor").optNonNegativeInt() ?: return null
        val revision = version.get("Revision").optNonNegativeInt() ?: return null
        return VdmVoiceBankVersion(major, minor, revision)
    }

    private fun JsonElement?.optNonNegativeInt(): Int? {
        if (this == null || !isJsonPrimitive) return null
        val primitive = asJsonPrimitive
        if (!primitive.isNumber) return null
        return try {
            BigDecimal(primitive.asString).intValueExact().takeIf { it >= 0 }
        } catch (_: NumberFormatException) {
            null
        } catch (_: ArithmeticException) {
            null
        }
    }
}
