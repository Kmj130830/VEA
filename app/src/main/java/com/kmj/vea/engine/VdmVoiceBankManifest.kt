package com.kmj.vea.engine

/**
 * Numeric VDM VoiceBank version tuple.
 *
 * The V7 manifest parser supplies these values as a dot-separated string.
 * VDM copies Major/Minor to VoiceBank +0x30/+0x34 and Revision to +0x38.
 */
data class VdmVoiceBankVersion(
    val major: Int,
    val minor: Int,
    val revision: Int
) {
    init {
        require(major >= 0 && minor >= 0 && revision >= 0) {
            "VDM VoiceBank version components must be non-negative."
        }
    }
}

data class VdmVoiceBankManifest(
    val bankName: String,
    val version: VdmVoiceBankVersion
)

/**
 * Reads the VoiceBank table from a VOCALOID 7 .vmanifest file.
 *
 * The VDM implementation verifies the vocaloid/7/voice-bank-manifest.v1
 * format, parses VoiceBank.Version as three decimal integers, then copies
 * the resulting tuple into the VoiceBank version fields. This reader models
 * only that verified part of the manifest contract.
 */
object VdmVoiceBankManifestReader {
    const val V7_MANIFEST_FORMAT = "vocaloid/7/voice-bank-manifest.v1"

    private val keyValuePattern = Regex("""^\\s*([A-Za-z][A-Za-z0-9_]*)\\s*=\\s*(.*?)\\s*$""")
    private val quotedValuePattern = Regex(""""([^"\\r\\n]*)"""")

    fun parse(contents: String): VdmVoiceBankManifest? {
        val lines = contents.removePrefix("\uFEFF").lineSequence().toList()
        val format = lines.firstNotNullOfOrNull { line ->
            parseAssignment(line)?.takeIf { it.first == "Format" }?.second
        } ?: return null
        if (format != V7_MANIFEST_FORMAT) return null

        val voiceBankHeader = lines.indexOfFirst { it.trim() == "[[VoiceBank]]" }
        if (voiceBankHeader < 0) return null

        var bankName: String? = null
        var versionText: String? = null
        for (line in lines.drop(voiceBankHeader + 1)) {
            val trimmed = line.trim()
            if (trimmed.startsWith("[[") && trimmed.endsWith("]]")) break
            val assignment = parseAssignment(line) ?: continue
            when (assignment.first) {
                "BankName" -> bankName = assignment.second
                "Version" -> versionText = assignment.second
            }
        }

        val parsedBankName = bankName?.takeIf { it.isNotBlank() } ?: return null
        val parsedVersion = parseVersion(versionText ?: return null) ?: return null
        return VdmVoiceBankManifest(parsedBankName, parsedVersion)
    }

    private fun parseAssignment(line: String): Pair<String, String>? {
        val match = keyValuePattern.matchEntire(line) ?: return null
        val rawValue = match.groupValues[2]
        val quoted = quotedValuePattern.matchEntire(rawValue)
        val value = quoted?.groupValues?.get(1) ?: rawValue.takeIf {
            it.isNotBlank() && !it.startsWith('"')
        } ?: return null
        return match.groupValues[1] to value
    }

    private fun parseVersion(value: String): VdmVoiceBankVersion? {
        val components = value.split('.', limit = 4)
        if (components.size != 3 || components.any { !it.matches(Regex("[0-9]+")) }) {
            return null
        }
        val major = components[0].toIntOrNull() ?: return null
        val minor = components[1].toIntOrNull() ?: return null
        val revision = components[2].toIntOrNull() ?: return null
        return runCatching { VdmVoiceBankVersion(major, minor, revision) }.getOrNull()
    }
}
