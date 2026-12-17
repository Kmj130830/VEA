package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class S5ApiNativePhoneCategoryFallbackTest {
    @Test
    fun matchesTheFourExactNativeShortLabelResults() {
        assertEquals(0, S5ApiNativePhoneCategoryFallback.returnValueOrNullAfterLookupMiss("SIL"))
        assertEquals(0, S5ApiNativePhoneCategoryFallback.returnValueOrNullAfterLookupMiss("Sil"))
        assertEquals(1, S5ApiNativePhoneCategoryFallback.returnValueOrNullAfterLookupMiss("BR"))
        assertEquals(1, S5ApiNativePhoneCategoryFallback.returnValueOrNullAfterLookupMiss("Br"))
    }

    @Test
    fun doesNotTurnOrdinaryCaseVariantsIntoFixedNativeResults() {
        listOf("sil", "br", "sIl", "bR", "a").forEach { label ->
            assertNull(
                label,
                S5ApiNativePhoneCategoryFallback.returnValueOrNullAfterLookupMiss(label)
            )
        }
    }

    @Test
    fun remainsSeparateFromEditorFacingCompatibilityOverrides() {
        assertEquals(0, S5ApiNativePhoneCategoryFallback.returnValueOrNullAfterLookupMiss("SIL"))
        assertEquals(1, S5ApiPhoneCategorySpecialCases.fixedIndexOrNull("SIL"))
        assertEquals(0, S5ApiPhoneCategoryMap.resolveRawNativeGroup("SIL"))
    }
}
