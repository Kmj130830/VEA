package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidFrameModelTreeSourceTest {
    private val frameKeys = S5ApiFrameModelPropertyKeys

    private fun frameModelObject(): String = """
        {
          "${frameKeys.INITIAL_OPERATOR_BANK}": {},
          "${frameKeys.STAGE_OBJECT_ARRAY}": [],
          "${frameKeys.PRE_STAGE_OPERATOR_ENABLED}": false,
          "${frameKeys.AUXILIARY_HISTORY_MATRIX_COLUMN_COUNT}": 0,
          "${frameKeys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}": 0,
          "${frameKeys.FINAL_OUTPUT_VECTOR_WIDTH}": 32
        }
    """.trimIndent()

    @Test
    fun extractsOnlyTheNativeDirectRootObjectAndIgnoresNestedDecoy() {
        val root = S5ModelObjectTree.parseUtf8(
            """
            {
              "${S5MegpoidFrameModelTreeSource.ROOT_OBJECT_KEY}":
                ${frameModelObject().replace("\n", "")},
              "nested": {
                "${S5MegpoidFrameModelTreeSource.ROOT_OBJECT_KEY}": {
                  "probe": 999
                }
              }
            }
            """.trimIndent().toByteArray()
        )

        val selected = S5MegpoidFrameModelTreeSource.extractFromVtb2Root(root)
        val index = S5ApiFrameModelTreeIndex.from(selected)

        assertEquals(32, index.finalOutputVectorWidth)
        assertEquals(
            null,
            selected.findByLookupKey("probe")
        )
    }

    @Test
    fun buildsTheGenericFrameTreeIndexFromTheVtb2Root() {
        val root = S5ModelObjectTree.parseUtf8(
            """
            {
              "${S5MegpoidFrameModelTreeSource.ROOT_OBJECT_KEY}":
                ${frameModelObject().replace("\n", "")}
            }
            """.trimIndent().toByteArray()
        )

        val index = S5MegpoidFrameModelTreeSource.buildIndexFromVtb2Root(root)

        assertEquals(32, index.finalOutputVectorWidth)
        assertEquals(0, index.stages.size)
    }

    @Test
    fun rejectsMissingOrNonObjectNativeFrameProperties() {
        val missing = S5ModelObjectTree.parseUtf8("""{"other":{}}""".toByteArray())
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameModelTreeSource.extractFromVtb2Root(missing)
        }

        val wrongType = S5ModelObjectTree.parseUtf8(
            """{"${S5MegpoidFrameModelTreeSource.ROOT_OBJECT_KEY}":[]}""".toByteArray()
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameModelTreeSource.extractFromVtb2Root(wrongType)
        }
    }
}
