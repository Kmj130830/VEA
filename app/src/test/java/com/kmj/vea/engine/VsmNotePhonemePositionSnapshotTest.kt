package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VsmNotePhonemePositionSnapshotTest {
    @Test
    fun preservesOriginalAndEditedArraysAsIndependentUnsignedRawValues() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = listOf(0L, 120L, 0x8000_0000L, 0xFFFF_FFFFL),
            editedRawU32 = listOf(0L, 96L, 0x8000_0000L)
        )

        assertEquals(4, snapshot.originalCount)
        assertEquals(3, snapshot.editedCount)
        assertEquals(0xFFFF_FFFFL, snapshot.originalPositionRaw(3))
        assertEquals(96L, snapshot.editedPositionRaw(1))
        assertArrayEquals(
            longArrayOf(0L, 120L, 0x8000_0000L, 0xFFFF_FFFFL),
            snapshot.copyOriginalRawU32()
        )
        assertArrayEquals(
            longArrayOf(0L, 96L, 0x8000_0000L),
            snapshot.copyEditedRawU32()
        )
    }

    @Test
    fun rejectsValuesOutsideUnsigned32BitRange() {
        assertThrows(IllegalArgumentException::class.java) {
            VsmNotePhonemePositionSnapshot(
                originalRawU32 = listOf(-1L),
                editedRawU32 = emptyList()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VsmNotePhonemePositionSnapshot(
                originalRawU32 = emptyList(),
                editedRawU32 = listOf(0x1_0000_0000L)
            )
        }
    }

    @Test
    fun allowsOriginalAndEditedPositionCountsToDiffer() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = listOf(100L, 200L, 300L),
            editedRawU32 = listOf(90L, 210L)
        )

        assertEquals(3, snapshot.originalCount)
        assertEquals(2, snapshot.editedCount)
    }

    @Test
    fun emptyPositionArraysAreValid() {
        val snapshot = VsmNotePhonemePositionSnapshot(
            originalRawU32 = emptyList(),
            editedRawU32 = emptyList()
        )

        assertEquals(0, snapshot.originalCount)
        assertEquals(0, snapshot.editedCount)
    }
}
