package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class VsmNotePhonemePositionSnapshotTest {
    @Test
    fun preservesOriginalVectorAndSparseOverridesAsSeparateStructures() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = listOf(0L, 120L, 0x8000_0000L, 0xFFFF_FFFFL),
            editedOverrides = listOf(
                VsmEditedPhonemePositionOverride(index = 1, rawValueU32 = 96L),
                VsmEditedPhonemePositionOverride(index = 3, rawValueU32 = 0xFFFF_FFFEL)
            )
        )

        assertEquals(4, snapshot.originalCount)
        assertEquals(120L, snapshot.originalPositionRaw(1))
        assertEquals(96L, snapshot.editedOverrideAt(1)!!.rawValueU32)
        assertEquals(0xFFFF_FFFEL, snapshot.editedOverrideAt(3)!!.rawValueU32)
        assertNull(snapshot.editedOverrideAt(2))
        assertArrayEquals(
            longArrayOf(0L, 120L, 0x8000_0000L, 0xFFFF_FFFFL),
            snapshot.copyOriginalRawU32()
        )
    }

    @Test
    fun convertsOriginalNoteRelativeOffsetsToAbsoluteSequenceTicks() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = listOf(0L, 96L, 0xFFFF_FFFFL),
            editedOverrides = emptyList()
        )

        assertEquals(12_345L, snapshot.originalPositionAbsoluteTick(12_345L, 0))
        assertEquals(12_441L, snapshot.originalPositionAbsoluteTick(12_345L, 1))
        assertEquals(4_294_979_640L, snapshot.originalPositionAbsoluteTick(12_345L, 2))
    }

    @Test
    fun convertsStoredOverrideWithoutReplacingOriginalPosition() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = listOf(100L, 200L),
            editedOverrides = listOf(
                VsmEditedPhonemePositionOverride(index = 1, rawValueU32 = 90L)
            )
        )

        assertEquals(700L, snapshot.originalPositionAbsoluteTick(500L, 1))
        assertEquals(590L, snapshot.editedOverrideAbsoluteTick(500L, 1))
        assertNull(snapshot.editedOverrideAbsoluteTick(500L, 0))
        assertEquals(200L, snapshot.originalPositionRaw(1))
    }

    @Test
    fun convertsOriginalAndEditedPositionsThroughTempoMapToSamples() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = listOf(96L, 192L),
            editedOverrides = listOf(
                VsmEditedPhonemePositionOverride(index = 1, rawValueU32 = 240L)
            )
        )
        val tempoMap = VsmTempoMap()

        // Note onset 240 + original offset 96 = tick 336 = 0.35 seconds.
        assertEquals(
            15_435L,
            snapshot.originalPositionSample(240L, 0, tempoMap, 44_100)
        )
        // The sparse override remains separate: 240 + 240 = tick 480.
        assertEquals(
            22_050L,
            snapshot.editedOverrideSample(240L, 1, tempoMap, 44_100)
        )
        assertEquals(192L, snapshot.originalPositionRaw(1))
    }

    @Test
    fun phonemeSampleConversionUsesPiecewiseTempoChanges() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = listOf(192L),
            editedOverrides = emptyList()
        )
        val tempoMap = VsmTempoMap(
            changes = listOf(
                VsmTempoChange(tick = 480, tempoHundredthsBpm = 6_000)
            )
        )

        // Note onset 384 + offset 192 = tick 576; the last 96 ticks use 60 BPM.
        assertEquals(
            30_870L,
            snapshot.originalPositionSample(384L, 0, tempoMap, 44_100)
        )
    }

    @Test
    fun effectivePositionViewUsesSparseOverridesOnlyWhenEditStateIsActive() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = listOf(100L, 200L, 300L),
            editedOverrides = listOf(
                VsmEditedPhonemePositionOverride(index = 1, rawValueU32 = 180L),
                VsmEditedPhonemePositionOverride(index = 7, rawValueU32 = 700L)
            )
        )

        assertEquals(listOf(100L, 200L, 300L), snapshot.effectivePositionsRawU32(false))
        assertEquals(listOf(100L, 180L, 300L), snapshot.effectivePositionsRawU32(true))
        assertEquals(3, snapshot.effectivePositionsRawU32(true).size)
    }

    @Test
    fun resolvesEffectivePositionsInOriginalIndexOrderToSamples() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = listOf(96L, 192L),
            editedOverrides = listOf(
                VsmEditedPhonemePositionOverride(index = 1, rawValueU32 = 240L)
            )
        )
        val tempoMap = VsmTempoMap(
            changes = listOf(
                VsmTempoChange(tick = 480, tempoHundredthsBpm = 6_000)
            )
        )

        val resolved = snapshot.resolveEffectivePositions(
            notePositionTick = 384L,
            overridesEligible = true,
            tempoMap = tempoMap,
            sampleRate = 44_100
        )

        assertEquals(listOf(0, 1), resolved.map { it.index })
        assertEquals(listOf(96L, 240L), resolved.map { it.offsetTicksU32 })
        assertEquals(listOf(480L, 624L), resolved.map { it.absoluteTick })
        assertEquals(listOf(22_050L, 35_280L), resolved.map { it.sampleIndex })
    }

    @Test
    fun inactiveEditStateDoesNotLeakStoredOverrideIntoResolvedTimeline() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = listOf(192L),
            editedOverrides = listOf(
                VsmEditedPhonemePositionOverride(index = 0, rawValueU32 = 240L)
            )
        )

        val resolved = snapshot.resolveEffectivePositions(
            notePositionTick = 0L,
            overridesEligible = false,
            tempoMap = VsmTempoMap(),
            sampleRate = 44_100
        )

        assertEquals(192L, resolved.single().offsetTicksU32)
        assertEquals(19_845L, resolved.single().sampleIndex)
    }

    @Test
    fun sparseOverridesDoNotChangeTheOriginalVectorCount() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = listOf(100L, 200L, 300L, 400L),
            editedOverrides = listOf(
                VsmEditedPhonemePositionOverride(index = 2, rawValueU32 = 290L)
            )
        )

        assertEquals(4, snapshot.originalCount)
        assertEquals(1, snapshot.editedOverrides.size)
    }

    @Test
    fun rejectsDuplicateOverrideIndices() {
        assertThrows(IllegalArgumentException::class.java) {
            VsmNotePhonemePositionSnapshot(
                originalRawU32 = listOf(100L, 200L),
                editedOverrides = listOf(
                    VsmEditedPhonemePositionOverride(index = 1, rawValueU32 = 90L),
                    VsmEditedPhonemePositionOverride(index = 1, rawValueU32 = 80L)
                )
            )
        }
    }

    @Test
    fun rejectsNegativeIndicesAndUnsignedOverflow() {
        assertThrows(IllegalArgumentException::class.java) {
            VsmEditedPhonemePositionOverride(index = -1, rawValueU32 = 0L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VsmEditedPhonemePositionOverride(index = 0, rawValueU32 = 0x1_0000_0000L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VsmNotePhonemePositionSnapshot(
                originalRawU32 = listOf(-1L),
                editedOverrides = emptyList()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VsmNotePhonemePositionSnapshot.absoluteSequenceTick(100L, -1L)
        }
    }

    @Test
    fun rejectsAbsoluteTickOverflowInsteadOfWrapping() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = listOf(1L),
            editedOverrides = emptyList()
        )

        assertThrows(ArithmeticException::class.java) {
            snapshot.originalPositionAbsoluteTick(Long.MAX_VALUE, 0)
        }
    }

    @Test
    fun acceptsEmptyOriginalVectorAndEmptyOverrideTree() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = emptyList(),
            editedOverrides = emptyList()
        )

        assertEquals(0, snapshot.originalCount)
        assertEquals(0, snapshot.editedOverrides.size)
    }
}
