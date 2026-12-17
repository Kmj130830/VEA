package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class S5ApiPhoneCategoryMapTest {
    @Test
    fun mapsARepresentativeFromEveryStaticCategory() {
        val examples = listOf(
            "sil" to 0, "br" to 1, "a" to 2, "ng" to 3,
            "g" to 4, "z" to 5, "j" to 6, "y" to 7,
            "r" to 8, "k" to 9, "sh" to 10, "ch" to 11,
            "cl" to 12, "junk" to 13
        )
        examples.forEach { (label, expected) ->
            assertEquals("label=$label", expected, S5ApiPhoneCategoryMap.resolve(label))
        }
        assertEquals(14, S5ApiPhoneCategoryMap.CATEGORY_COUNT)
    }

    @Test
    fun everyStaticCategoryMemberResolvesToItsNativeGroupOrdinal() {
        val expectedGroupSizes = listOf(3, 3, 76, 6, 7, 4, 2, 19, 4, 8, 9, 8, 1, 1)
        assertEquals(S5ApiPhoneCategoryMap.CATEGORY_COUNT, expectedGroupSizes.size)

        expectedGroupSizes.forEachIndexed { categoryIndex, expectedSize ->
            val labels = S5ApiPhoneCategoryMap.labelsInCategory(categoryIndex)
            assertEquals("category=$categoryIndex", expectedSize, labels.size)
            labels.forEach { label ->
                // The native resolver canonicalizes aliases before looking up
                // the numeric group. Some original group-2 spellings therefore
                // resolve to the canonical glide group (for example yE_r+1 -> y).
                val canonical = VsmPhoneLabelCanonicalizer.canonicalize(label)
                val expectedIndex = when (canonical) {
                    "SIL", "Sil" -> 0
                    "Br", "BR" -> 1
                    else -> (0 until S5ApiPhoneCategoryMap.FALLBACK_CATEGORY_INDEX)
                        .firstOrNull { canonical in S5ApiPhoneCategoryMap.labelsInCategory(it) }
                        ?: S5ApiPhoneCategoryMap.FALLBACK_CATEGORY_INDEX
                }
                assertEquals(
                    "label=$label nativeGroup=$categoryIndex canonical=$canonical",
                    expectedIndex,
                    S5ApiPhoneCategoryMap.resolve(label)
                )
            }
        }
    }

    @Test
    fun preservesCaseSensitiveOverrides() {
        assertEquals(0, S5ApiPhoneCategoryMap.resolve("sil"))
        val expected = mapOf(
            "SIL" to 0,
            "Sil" to 0,
            "Br" to 1,
            "BR" to 1,
            "br" to 1
        )
        expected.forEach { (label, index) ->
            assertEquals(label, index, S5ApiPhoneCategoryMap.resolve(label))
        }
    }

    @Test
    fun mapsPunctuationBearingLabelsFromStaticTables() {
        assertEquals(2, S5ApiPhoneCategoryMap.resolve("i_n"))
        assertEquals(2, S5ApiPhoneCategoryMap.resolve("@N"))
        assertEquals(8, S5ApiPhoneCategoryMap.resolve("4"))
        assertEquals(9, S5ApiPhoneCategoryMap.resolve("k_h"))
        assertEquals(10, S5ApiPhoneCategoryMap.resolve("s\\"))
        assertEquals(11, S5ApiPhoneCategoryMap.resolve("ts\\"))
        assertEquals(11, S5ApiPhoneCategoryMap.resolve("ts`_h"))
    }

    @Test
    fun resolvesAliasesBeforeCategoryLookup() {
        assertEquals(10, S5ApiPhoneCategoryMap.resolve("x"))
        assertEquals(10, S5ApiPhoneCategoryMap.resolve("s`"))
        assertEquals(11, S5ApiPhoneCategoryMap.resolve("ts\\_h"))
        assertEquals(7, S5ApiPhoneCategoryMap.resolve("ia+0"))
        assertEquals(2, S5ApiPhoneCategoryMap.resolve("ia+1"))
        assertEquals(2, S5ApiPhoneCategoryMap.resolve("y|CH"))
    }

    @Test
    fun appliesNativeAsciiFilteringToUnknownSpellings() {
        assertEquals(2, S5ApiPhoneCategoryMap.resolve("_a_"))
        assertEquals(3, S5ApiPhoneCategoryMap.resolve("n!"))
        assertEquals(8, S5ApiPhoneCategoryMap.resolve("4+"))
        assertEquals(13, S5ApiPhoneCategoryMap.resolve("@#$"))
        assertEquals(13, S5ApiPhoneCategoryMap.resolve("not-a-phone"))
    }

    @Test
    fun rawNativeLookupPreservesExactGroupsWithoutAliasOverrides() {
        assertEquals(0, S5ApiPhoneCategoryMap.resolveRawNativeGroup("SIL"))
        assertEquals(0, S5ApiPhoneCategoryMap.resolveRawNativeGroup("Sil"))
        assertEquals(0, S5ApiPhoneCategoryMap.resolveRawNativeGroup("sil"))

        assertEquals(1, S5ApiPhoneCategoryMap.resolveRawNativeGroup("BR"))
        assertEquals(1, S5ApiPhoneCategoryMap.resolveRawNativeGroup("Br"))
        assertEquals(1, S5ApiPhoneCategoryMap.resolveRawNativeGroup("br"))

        // The raw lookup leaves aliases untouched; ia+0 is also an explicit
        // member of native group 7, whereas x and s` have no raw entry.
        assertEquals(13, S5ApiPhoneCategoryMap.resolveRawNativeGroup("x"))
        assertEquals(13, S5ApiPhoneCategoryMap.resolveRawNativeGroup("s`"))
        assertEquals(7, S5ApiPhoneCategoryMap.resolveRawNativeGroup("ia+0"))
        assertEquals(7, S5ApiPhoneCategoryMap.resolveRawNativeGroup("y"))
    }

    @Test
    fun returnsDefensiveCategoryCopies() {
        assertEquals(setOf("sil", "Sil", "SIL"), S5ApiPhoneCategoryMap.labelsInCategory(0))
        assertEquals(setOf("junk"), S5ApiPhoneCategoryMap.labelsInCategory(13))
    }
}
