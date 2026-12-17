package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VsmAlignedPhoneFeaturePreparerTest {
    @Test
    fun preparesDurationCategoryAndLeadingBangFlag() {
        val input = listOf(
            VsmPhoneEvent(0.00, 0.08, "a", 10),
            VsmPhoneEvent(0.08, 0.12, "-", 11),
            VsmPhoneEvent(0.12, 0.20, "SIL", 12),
            VsmPhoneEvent(0.20, 0.30, "Br", 13),
            VsmPhoneEvent(0.30, 0.40, "ia+1", 14),
            VsmPhoneEvent(0.40, 0.50, "!sh", 15)
        )
        val prepared = VsmAlignedPhoneFeaturePreparer.prepare(
            input, minimumPhoneSeconds = 0.001f, maximumPhoneSeconds = 0.1f
        )
        assertEquals(listOf("a", "SIL", "Br", "ah", "!sh"), prepared.map { it.event.phoneLabel })
        assertEquals(listOf(2, 1, 1, 2, 10), prepared.map { it.categoryIndex })
        assertEquals(listOf(false, false, false, false, true), prepared.map { it.hasLeadingBang })
        assertEquals(1, prepared[1].fixedCategoryIndex)
        assertEquals(1, prepared[2].fixedCategoryIndex)
        assertEquals(listOf(10, 12, 13, 14, 15), prepared.map { it.event.opaqueSourceU32 })
        assertTrue(prepared.all { it.normalizedDuration in -1.0f..1.0f })
    }

    @Test
    fun resolvesOrdinaryPhonesAndUnknownLabels() {
        val result = VsmAlignedPhoneFeaturePreparer.prepare(
            listOf(
                VsmPhoneEvent(0.0, 0.04, "sh", 0),
                VsmPhoneEvent(0.04, 0.08, "unknown", 1)
            ),
            minimumPhoneSeconds = 0.001f, maximumPhoneSeconds = 0.1f
        )
        assertEquals(listOf(10, 13), result.map { it.categoryIndex })
    }

    @Test
    fun buildsAlignedFeaturesWithTheModelBackedNativeCategoryMap() {
        val nativeIndex = S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(
            S5ModelObjectTree.parseUtf8(
                """{
                    "${S5MegpoidNativePhoneCategoryIndex.PROPERTY_KEY}":{
                        "sil":0,"br":1,"junk":2,"N":3,"h":25,"sh":49,"4":130
                    }
                }"""
            )
        )
        val source = listOf(
            VsmPhoneEvent(0.00, 0.05, "sil", 0),
            VsmPhoneEvent(0.05, 0.10, "N\\", 1),
            VsmPhoneEvent(0.10, 0.15, "!sh", 2),
            VsmPhoneEvent(0.15, 0.20, "4", 3)
        )

        val prepared = VsmAlignedPhoneFeaturePreparer.prepareWithNativeCategoryIndex(
            source = source,
            minimumPhoneSeconds = 0.001f,
            maximumPhoneSeconds = 0.1f,
            nativeCategoryIndex = nativeIndex
        )

        assertEquals(listOf("sil", "N\\", "!sh", "4"), prepared.map { it.event.phoneLabel })
        assertEquals(listOf(0, 3, 49, 130), prepared.map { it.categoryIndex })
        assertEquals(listOf(false, false, true, false), prepared.map { it.hasLeadingBang })
    }

    @Test
    fun noPhoneEventsProducesNoFeatureRows() {
        assertTrue(
            VsmAlignedPhoneFeaturePreparer.prepare(
                emptyList(), minimumPhoneSeconds = 0.001f, maximumPhoneSeconds = 0.1f
            ).isEmpty()
        )
    }
}
