package com.kmj.vea.engine

import com.kmj.vea.data.VeaTrack
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class VocaloidAiEngineAdapterG2paTest {
    @Test
    fun installedMegpoidManifestSelectsTheFixedAiNasalTailMode() {
        val engine = engineForVersion(major = 7)
        val plan = engine.planJapaneseNasalTailUpdates(
            track = megpoidTrack(),
            cursorNotes = cursorNotes(),
            range = tailRange(),
            managerLanguageId = 7
        )

        assertEquals(
            listOf(G2paJapaneseNasalTailUpdate(
                0,
                "N" + '\\',
                phonemesValid = true,
                languageId = 7,
                nativeOptionFlags = 0x0F,
                nativeMode = 0x26
            )),
            plan.updates
        )
    }

    @Test
    fun installedLegacyVoiceBankVersionSelectsContextualNextNoteMode() {
        val engine = engineForVersion(major = 5)
        val plan = engine.planJapaneseNasalTailUpdates(
            track = megpoidTrack(),
            cursorNotes = cursorNotes(),
            range = tailRange(),
            managerLanguageId = 7
        )

        assertEquals(
            listOf(G2paJapaneseNasalTailUpdate(
                0,
                "N'",
                phonemesValid = true,
                languageId = 7,
                nativeOptionFlags = 0x0F,
                nativeMode = 0x26
            )),
            plan.updates
        )
    }

    @Test
    fun boundPlannerResolvesContextualTailWriteToTheNativePartNoteId() {
        val engine = engineForVersion(major = 5)
        val chain = G2paNoteCursorChainBuilder.build(
            listOf(
                G2paNoteCursorNode(
                    partId = "native-part",
                    noteId = "nasal-note",
                    partNoteIndex = 4,
                    positionTick = 960,
                    snapshot = cursorNotes()[0]
                ),
                G2paNoteCursorNode(
                    partId = "native-part",
                    noteId = "following-note",
                    partNoteIndex = 9,
                    positionTick = 960,
                    snapshot = cursorNotes()[1]
                )
            )
        ).single()

        val plan = engine.planJapaneseNasalTailUpdates(
            track = megpoidTrack(),
            cursorChain = chain,
            startCursorIndex = 0,
            consumedNoteCount = 1,
            managerLanguageId = 7
        )

        assertEquals("native-part", plan.partId)
        assertEquals(960L, plan.positionTick)
        assertEquals(listOf("nasal-note"), plan.updates.map { it.noteId })
        assertEquals("N'", plan.updates.single().update.phonemes)
        assertEquals(0, plan.updates.single().update.cursorIndex)
    }

    @Test
    fun providerIsKeyedByTheTrackVoiceBankIdAndUnknownBanksUseVsmFallback() {
        val engine = engineForVersion(major = 5)
        val unknownTrack = megpoidTrack().copy(singerId = "not-installed")
        val plan = engine.planJapaneseNasalTailUpdates(
            track = unknownTrack,
            cursorNotes = cursorNotes(),
            range = tailRange(),
            managerLanguageId = 7
        )

        // A failed lookup in native VSM falls back to nonzero byte 1.
        assertEquals(
            listOf(G2paJapaneseNasalTailUpdate(
                0,
                "N" + '\\',
                phonemesValid = true,
                languageId = 7,
                nativeOptionFlags = 0x0F,
                nativeMode = 0x26
            )),
            plan.updates
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsAudioTracksBeforePlanningG2paUpdates() {
        engineForVersion(major = 7).planJapaneseNasalTailUpdates(
            track = megpoidTrack().copy(kind = "AUDIO"),
            cursorNotes = cursorNotes(),
            range = tailRange(),
            managerLanguageId = 7
        )
    }

    private fun engineForVersion(major: Int): VocaloidAiEngineAdapter {
        val installed = MegpoidV7PackageInstaller.InstalledPackage(
            directory = File("/virtual/voicebanks/ai_megpoid_v7"),
            modelFiles = emptyMap(),
            componentId = "BEAF64G3DYXLRECA",
            manifestFile = File("/virtual/voicebanks/ai_megpoid_v7/BEAF64G3DYXLRECA.vmanifest"),
            manifest = VdmVoiceBankManifest(
                bankName = "AI_Megpoid",
                version = VdmVoiceBankVersion(major, 0, 0)
            )
        )
        return VocaloidAiEngineAdapter.withInstalledMegpoid(installed)
    }

    private fun megpoidTrack() = VeaTrack(
        name = "Vocal 1",
        singerId = "ai_megpoid_v7",
        singerName = "AI Megpoid",
        singerSourceUri = "file:///virtual/voicebanks/ai_megpoid_v7"
    )

    private fun cursorNotes() = listOf(
        G2paNoteSnapshot(
            lyric = "ん",
            phonemes = "",
            phonemeWriteBlocked = false,
            phonemesValid = false,
            languageId = 7
        ),
        G2paNoteSnapshot(
            lyric = "き",
            phonemes = "",
            phonemeWriteBlocked = false,
            phonemesValid = true,
            languageId = 7
        )
    )

    private fun tailRange() = G2paJapaneseNasalTailRange(
        startInclusive = 0,
        endExclusive = 1
    )
}
