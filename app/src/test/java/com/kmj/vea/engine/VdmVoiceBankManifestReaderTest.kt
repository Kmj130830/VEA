package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VdmVoiceBankManifestReaderTest {
    private val megpoidManifest = """
        Format="vocaloid/7/voice-bank-manifest.v1"
        [[VoiceBank]]
        BankName="AI_Megpoid"
        Version="7.0.0"
        DefaultStyleID="181b8942-ba8d-41a2-bbbb-4a30bd64e470"
        Languages=19
        [[VoiceType]]
        VoiceTypeID="05DC35C3-D735-4A31-AE7F-7F30616E0AFB"
        VoiceTypeName="Native"
        Version="99.99.99"
        [[/VoiceType]]
    """.trimIndent()

    @Test
    fun readsTheVerifiedMegpoidV7ManifestVersionTuple() {
        assertEquals(
            VdmVoiceBankManifest(
                bankName = "AI_Megpoid",
                version = VdmVoiceBankVersion(7, 0, 0)
            ),
            VdmVoiceBankManifestReader.parse(megpoidManifest)
        )
    }

    @Test
    fun readsVersionOnlyFromTheVoiceBankSection() {
        val parsed = VdmVoiceBankManifestReader.parse(megpoidManifest)
        assertEquals(VdmVoiceBankVersion(7, 0, 0), parsed?.version)
    }

    @Test
    fun acceptsUtf8BomAndWhitespaceAroundAssignments() {
        val manifest = """
            Format = "vocaloid/7/voice-bank-manifest.v1"
            [[VoiceBank]]
            BankName = "AI_Megpoid"
            Version = "7.2.1"
        """.trimIndent()

        assertEquals(
            VdmVoiceBankVersion(7, 2, 1),
            VdmVoiceBankManifestReader.parse("\uFEFF$manifest")?.version
        )
    }

    @Test
    fun resolvesManifestMajorOnlyForKnownMegpoidVoiceBankIdentifiers() {
        val manifest = VdmVoiceBankManifest(
            bankName = "AI_Megpoid",
            version = VdmVoiceBankVersion(7, 0, 0)
        )

        assertEquals(
            7,
            MegpoidV7PackageInstaller.versionMajorForVoiceBankId("ai_megpoid_v7", manifest)
        )
        assertEquals(
            7,
            MegpoidV7PackageInstaller.versionMajorForVoiceBankId("BEAF64G3DYXLRECA", manifest)
        )
        assertEquals(
            7,
            MegpoidV7PackageInstaller.versionMajorForVoiceBankId("AI_Megpoid", manifest)
        )
        assertNull(
            MegpoidV7PackageInstaller.versionMajorForVoiceBankId("some-other-bank", manifest)
        )
        assertNull(
            MegpoidV7PackageInstaller.versionMajorForVoiceBankId("ai_megpoid_v7", null)
        )
        assertNull(
            MegpoidV7PackageInstaller.versionMajorForVoiceBankId(
                "ai_megpoid_v7",
                VdmVoiceBankManifest("different_bank", VdmVoiceBankVersion(7, 0, 0))
            )
        )
    }

    @Test
    fun parsedMegpoidManifestSelectsTheNativeAiVoiceBankNasalTailMode() {
        val manifest = requireNotNull(VdmVoiceBankManifestReader.parse(megpoidManifest))
        val provider = G2paJapaneseVoiceBankVersionProvider { voiceBankId ->
            MegpoidV7PackageInstaller.versionMajorForVoiceBankId(voiceBankId, manifest)
        }

        assertEquals(
            G2paJapaneseNasalTailMode.FIXED_NASAL,
            G2paJapaneseNasalTailModeResolver.resolve("ai_megpoid_v7", provider)
        )
        assertEquals(
            G2paJapaneseNasalTailMode.FIXED_NASAL,
            G2paJapaneseNasalTailModeResolver.resolve("BEAF64G3DYXLRECA", provider)
        )
        assertEquals(
            G2paJapaneseNasalTailMode.FIXED_NASAL,
            G2paJapaneseNasalTailModeResolver.resolve("unknown-bank", provider)
        )
    }

    @Test
    fun rejectsUnsupportedManifestFormat() {
        val unsupported = megpoidManifest.replace(
            VdmVoiceBankManifestReader.V7_MANIFEST_FORMAT,
            "vocaloid/6/voice-bank-manifest.v1"
        )
        assertNull(VdmVoiceBankManifestReader.parse(unsupported))
    }

    @Test
    fun rejectsMissingVoiceBankSectionOrRequiredFields() {
        assertNull(
            VdmVoiceBankManifestReader.parse(
                """Format="vocaloid/7/voice-bank-manifest.v1" """
            )
        )
        assertNull(
            VdmVoiceBankManifestReader.parse(
                """Format="vocaloid/7/voice-bank-manifest.v1"
                [[VoiceBank]]
                Version="7.0.0"
                """.trimIndent()
            )
        )
        assertNull(
            VdmVoiceBankManifestReader.parse(
                """Format="vocaloid/7/voice-bank-manifest.v1"
                [[VoiceBank]]
                BankName="AI_Megpoid"
                """.trimIndent()
            )
        )
    }

    @Test
    fun rejectsMalformedOrOutOfRangeVersionComponents() {
        val invalidVersions = listOf(
            "7.0",
            "7.0.0.1",
            "7.x.0",
            "-1.0.0",
            "7.-1.0",
            "7.0.+1",
            "2147483648.0.0",
            "7.2147483648.0",
            "7.0.2147483648",
            ""
        )

        invalidVersions.forEach { value ->
            val manifest = megpoidManifest.replace("Version=\"7.0.0\"", "Version=\"$value\"")
            assertNull("Expected invalid version $value to be rejected", VdmVoiceBankManifestReader.parse(manifest))
        }
    }

    @Test
    fun acceptsAnUnquotedVersionValueAfterParsingTheSameThreeComponents() {
        val manifest = megpoidManifest.replace("Version=\"7.0.0\"", "Version=7.0.0")
        assertEquals(
            VdmVoiceBankVersion(7, 0, 0),
            VdmVoiceBankManifestReader.parse(manifest)?.version
        )
    }
}
