package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativePhoneCategoryIndexTest {
    private fun contextWithMap(mapJson: String): S5ModelObjectTree =
        S5ModelObjectTree.parseUtf8(
            """{"${S5MegpoidNativePhoneCategoryIndex.PROPERTY_KEY}":$mapJson}"""
        )

    @Test
    fun loadsExactModelLabelsAndNativeNumericIds() {
        val index = S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(
            contextWithMap(
                """{"sil":0,"br":1,"junk":2,"N":3,"N\\":4,"i\\":5,"Sil":6}"""
            )
        )

        assertEquals(7, index.size)
        assertEquals(6, index.maximumCategoryIndex)
        assertEquals(7, index.categoryWidth)
        assertEquals(0, index.resolveExact("sil"))
        assertEquals(1, index.resolveExact("br"))
        assertEquals(2, index.resolveExact("junk"))
        assertEquals(3, index.resolveExact("N"))
        assertEquals(4, index.resolveExact("N\\"))
        assertEquals(5, index.resolveExact("i\\"))
        assertEquals(6, index.resolveExact("Sil"))
        assertNull(index.resolveExact("SIL"))
        assertNull(index.resolveExact("n"))
    }

    @Test
    fun resolvesTheNativeMapFromTheModeThreeSelectedModelContext() {
        val source = S5MegpoidFrameModelTreeSource
        val root = S5ModelObjectTree.parseUtf8(
            """{
                "${source.MODEL_MODE_PROPERTY_KEY}":"${source.MODEL_MODE_THREE_VALUE}",
                "${source.NATIVE_PHONE_CATEGORY_MAP_KEY}":{"sil":99},
                "${source.MODEL_MODE_CONTEXT_KEY}":{
                    "${source.NATIVE_PHONE_CATEGORY_MAP_KEY}":{"sil":0,"br":1,"a":4}
                }
            }"""
        )

        val index = S5MegpoidNativePhoneCategoryIndex.fromModelRoot(root, renderMode = 3)

        assertEquals(3, index.size)
        assertEquals(0, index.requireExact("sil"))
        assertEquals(1, index.requireExact("br"))
        assertEquals(4, index.requireExact("a"))
        assertThrows(IllegalArgumentException::class.java) {
            index.requireExact("missing")
        }
    }

    @Test
    fun requiresTheNativeMapToBeAnObjectOfNonNegativeIntegralInt32Values() {
        val missing = S5ModelObjectTree.parseUtf8("""{"other":{}}""")
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(missing)
        }

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(
                contextWithMap("""["sil",0]""")
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(
                contextWithMap("""{"sil":"0"}""")
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(
                contextWithMap("""{"sil":1.5}""")
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(
                contextWithMap("""{"sil":-1}""")
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(
                contextWithMap("""{"sil":2147483648}""")
            )
        }
    }

    @Test
    fun validatesDescriptorWidthAgainstMaximumNativeCategoryIdPlusOne() {
        val index = S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(
            contextWithMap("""{"sil":0,"br":1,"N":136}""")
        )

        assertEquals(3, index.size)
        assertEquals(136, index.maximumCategoryIndex)
        assertEquals(137, index.categoryWidth)
        index.requireCategoryWidthMatches(137)
        assertThrows(IllegalArgumentException::class.java) {
            index.requireCategoryWidthMatches(136)
        }
        assertThrows(IllegalArgumentException::class.java) {
            index.requireCategoryWidthMatches(14)
        }
    }

    @Test
    fun resolvesNativeLabelsInTheSameOrderAsTheVendorLookup() {
        val index = S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(
            contextWithMap(
                """{
                    "sil":0,"br":1,"N":3,"sh":49,"h":25,"x":118,
                    "i_n":88,"i\\":87,"ia+0":90,"s`":95,"4":130
                }"""
            )
        )

        // Direct-table labels keep their original key when it exists.
        assertEquals(118, index.resolveNativeLabel("x"))
        assertEquals(88, index.resolveNativeLabel("i_n"))
        assertEquals(87, index.resolveNativeLabel("i\\"))
        assertEquals(90, index.resolveNativeLabel("ia+0"))
        assertEquals(95, index.resolveNativeLabel("s`"))

        // Non-direct labels pass through the native ASCII filter.
        assertEquals(3, index.resolveNativeLabel("N\\"))
        assertEquals(49, index.resolveNativeLabel("!sh"))
        assertEquals(130, index.resolveNativeLabel("4"))

        // The short-label return gate is case-sensitive and separate from
        // the model's lowercase sil/br entries.
        assertEquals(0, index.resolveNativeLabel("SIL"))
        assertEquals(0, index.resolveNativeLabel("Sil"))
        assertEquals(1, index.resolveNativeLabel("BR"))
        assertEquals(1, index.resolveNativeLabel("Br"))
        assertEquals(0, index.resolveNativeLabel("sil"))
        assertEquals(1, index.resolveNativeLabel("br"))
        assertEquals(0, index.resolveNativeLabel("unknown"))
    }

    @Test
    fun returnedMapCopyCannotMutateTheIndex() {
        val index = S5MegpoidNativePhoneCategoryIndex.fromSelectedModelContext(
            contextWithMap("""{"sil":0,"br":1}""")
        )
        val copy = index.copyLabelToIndex().toMutableMap()
        copy["sil"] = 99
        copy["new"] = 2

        assertEquals(0, index.resolveExact("sil"))
        assertNull(index.resolveExact("new"))
    }
}
