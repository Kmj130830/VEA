package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidFrameModelTreeSourceTest {
    private val frameKeys = S5ApiFrameModelPropertyKeys

    private fun frameModelObject(outputWidth: Int = 32): String = """
        {
          "${frameKeys.FRAME_CONFIGURATION}": {
            "${frameKeys.PRE_STAGE_OPERATOR_ENABLED}": false,
            "${frameKeys.AUXILIARY_HISTORY_MATRIX_COLUMN_COUNT}": 0,
            "${frameKeys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}": 0,
            "${frameKeys.FINAL_OUTPUT_VECTOR_WIDTH}": $outputWidth
          },
          "${frameKeys.INITIAL_OPERATOR_BANK}": {},
          "${frameKeys.STAGE_OBJECT_ARRAY}": []
        }
    """.trimIndent()

    @Test
    fun resolvesModeThreeFromTheActualMegpoidSettingToken() {
        val root = S5ModelObjectTree.parseUtf8(
            """
            {
              "${S5MegpoidFrameModelTreeSource.MODEL_MODE_PROPERTY_KEY}":
                "${S5MegpoidFrameModelTreeSource.MODEL_MODE_THREE_VALUE}",
              "${S5MegpoidFrameModelTreeSource.MODEL_MODE_CONTEXT_KEY}": {
                "${S5MegpoidFrameModelTreeSource.SELECTED_CONTEXT_OBJECT_KEY}":
                  ${frameModelObject(128).replace("\n", "")}
              }
            }
            """.trimIndent().toByteArray()
        )

        assertEquals(3, S5MegpoidFrameModelTreeSource.resolvePrimaryRenderMode(root))
        val index = S5MegpoidFrameModelTreeSource.buildIndexForPrimaryDescriptor(root)
        assertEquals(128, index.finalOutputVectorWidth)
    }

    @Test
    fun resolvesAllThreeNativeModeTokensAndDefaultsUnknownOrMissingValuesToZero() {
        val source = S5MegpoidFrameModelTreeSource
        val expected = listOf(
            source.MODEL_MODE_ONE_VALUE to 1,
            source.MODEL_MODE_TWO_VALUE to 2,
            source.MODEL_MODE_THREE_VALUE to 3,
            "unrecognized-mode-token" to 0
        )
        expected.forEach { (token, mode) ->
            val root = S5ModelObjectTree.parseUtf8(
                """{"${source.MODEL_MODE_PROPERTY_KEY}":"$token"}""".toByteArray()
            )
            assertEquals(mode, source.resolvePrimaryRenderMode(root))
        }
        val missing = S5ModelObjectTree.parseUtf8("""{"unrelated":1}""".toByteArray())
        assertEquals(0, source.resolvePrimaryRenderMode(missing))
    }

    @Test
    fun rejectsNonStringNativeModeProperty() {
        val root = S5ModelObjectTree.parseUtf8(
            """{"${S5MegpoidFrameModelTreeSource.MODEL_MODE_PROPERTY_KEY}":3}"""
                .toByteArray()
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameModelTreeSource.resolvePrimaryRenderMode(root)
        }
    }

    @Test
    fun extractsOnlyTheDirectChildFromTheAlreadySelectedContext() {
        val root = S5ModelObjectTree.parseUtf8(
            """
            {
              "modeSelectedContext": {
                "${S5MegpoidFrameModelTreeSource.SELECTED_CONTEXT_OBJECT_KEY}":
                  ${frameModelObject().replace("\n", "")},
                "nested": {
                  "${S5MegpoidFrameModelTreeSource.SELECTED_CONTEXT_OBJECT_KEY}": {
                    "probe": 999
                  }
                }
              }
            }
            """.trimIndent().toByteArray()
        )
        val selectedContext = checkNotNull(root.subtreeAtPath("modeSelectedContext"))

        val selected = S5MegpoidFrameModelTreeSource
            .extractFromSelectedModelContext(selectedContext)
        val index = S5ApiFrameModelTreeIndex.from(selected)

        assertEquals(32, index.finalOutputVectorWidth)
        assertEquals(null, selected.findByLookupKey("probe"))
    }

    @Test
    fun primaryDescriptorUsesRootForModesOutsideTwoAndThree() {
        val root = S5ModelObjectTree.parseUtf8(
            """
            {
              "${S5MegpoidFrameModelTreeSource.SELECTED_CONTEXT_OBJECT_KEY}":
                ${frameModelObject(64).replace("\n", "")},
              "${S5MegpoidFrameModelTreeSource.MODEL_MODE_CONTEXT_KEY}": {
                "${S5MegpoidFrameModelTreeSource.SELECTED_CONTEXT_OBJECT_KEY}":
                  ${frameModelObject(32).replace("\n", "")}
              }
            }
            """.trimIndent().toByteArray()
        )

        for (mode in listOf(0, 1, 4)) {
            val index = S5MegpoidFrameModelTreeSource
                .buildIndexForPrimaryDescriptor(root, mode)
            assertEquals(64, index.finalOutputVectorWidth)
        }
    }

    @Test
    fun primaryDescriptorSelectsTheModeChildForModesTwoAndThree() {
        val root = S5ModelObjectTree.parseUtf8(
            """
            {
              "${S5MegpoidFrameModelTreeSource.SELECTED_CONTEXT_OBJECT_KEY}":
                ${frameModelObject(64).replace("\n", "")},
              "${S5MegpoidFrameModelTreeSource.MODEL_MODE_CONTEXT_KEY}": {
                "${S5MegpoidFrameModelTreeSource.SELECTED_CONTEXT_OBJECT_KEY}":
                  ${frameModelObject(32).replace("\n", "")}
              }
            }
            """.trimIndent().toByteArray()
        )

        for (mode in listOf(2, 3)) {
            val index = S5MegpoidFrameModelTreeSource
                .buildIndexForPrimaryDescriptor(root, mode)
            assertEquals(32, index.finalOutputVectorWidth)
        }
    }

    @Test
    fun buildsTheGenericFrameTreeIndexFromTheSelectedContext() {
        val root = S5ModelObjectTree.parseUtf8(
            """
            {
              "selected": {
                "${S5MegpoidFrameModelTreeSource.SELECTED_CONTEXT_OBJECT_KEY}":
                  ${frameModelObject().replace("\n", "")}
              }
            }
            """.trimIndent().toByteArray()
        )
        val selectedContext = checkNotNull(root.subtreeAtPath("selected"))

        val index = S5MegpoidFrameModelTreeSource
            .buildIndexFromSelectedModelContext(selectedContext)

        assertEquals(32, index.finalOutputVectorWidth)
        assertEquals(0, index.stages.size)
    }

    @Test
    fun rejectsMissingOrNonObjectFramePropertiesInTheSelectedContext() {
        val missing = S5ModelObjectTree.parseUtf8("""{"other":{}}""".toByteArray())
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameModelTreeSource.extractFromSelectedModelContext(missing)
        }

        val wrongType = S5ModelObjectTree.parseUtf8(
            """{"${S5MegpoidFrameModelTreeSource.SELECTED_CONTEXT_OBJECT_KEY}":[]}"""
                .toByteArray()
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidFrameModelTreeSource.extractFromSelectedModelContext(wrongType)
        }
    }

    @Test
    fun rejectsMissingRequiredModeChildForModesTwoAndThree() {
        val root = S5ModelObjectTree.parseUtf8("""{"other":{}}""".toByteArray())
        for (mode in listOf(2, 3)) {
            assertThrows(IllegalArgumentException::class.java) {
                S5MegpoidFrameModelTreeSource.selectPrimaryDescriptorContext(root, mode)
            }
        }
    }
}
