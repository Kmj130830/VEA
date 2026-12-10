package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFrameModelNativeGeometryTest {
    private fun tree(
        initialCount: String = "1",
        inputWidths: String = "418",
        channels: String = "64",
        innerCount: String = "3",
        outputWidth: String = "128"
    ): S5ModelObjectTree {
        val keys = S5ApiFrameModelPropertyKeys
        val geometry = S5ApiFrameModelNativeGeometry
        val json = """
            {
              "${keys.FRAME_CONFIGURATION}": {
                "${geometry.INITIAL_OPERATOR_COUNT_KEY}": $initialCount,
                "${geometry.INITIAL_INPUT_FEATURE_WIDTHS_KEY}": $inputWidths,
                "${geometry.CHANNEL_COUNT_KEY}": $channels,
                "${geometry.INNER_OPERATOR_COUNT_KEY}": $innerCount,
                "${keys.FINAL_OUTPUT_VECTOR_WIDTH}": $outputWidth
              }
            }
        """.trimIndent()
        return S5ModelObjectTree.parseUtf8(json.toByteArray())
    }

    @Test
    fun readsTheRecoveredMegpoidMatrixGeometryFromNativeConfiguration() {
        val geometry = S5ApiFrameModelNativeGeometry.from(tree())

        assertEquals(1, geometry.initialOperatorCount)
        assertEquals(listOf(418), geometry.initialInputFeatureWidths)
        assertEquals(64, geometry.channelCount)
        assertEquals(3, geometry.innerOperatorCount)
        assertEquals(128, geometry.finalOutputVectorWidth)

        // These dimensions reproduce the observed model tensor element counts.
        assertEquals(
            26_752,
            geometry.initialInputFeatureWidths.single() *
                geometry.channelCount * geometry.initialOperatorCount
        )
        assertEquals(
            24_576,
            (2 * geometry.channelCount) * geometry.channelCount *
                geometry.innerOperatorCount
        )
        assertEquals(
            8_192,
            geometry.finalOutputVectorWidth * geometry.channelCount
        )
    }

    @Test
    fun readsPerOperatorInputWidthsWhenNativeConfigStoresAnArray() {
        val geometry = S5ApiFrameModelNativeGeometry.from(
            tree(initialCount = "2", inputWidths = "[418, 420]")
        )
        assertEquals(2, geometry.initialOperatorCount)
        assertEquals(listOf(418, 420), geometry.initialInputFeatureWidths)
    }

    @Test
    fun rejectsInputWidthCountThatDoesNotMatchInitialOperatorCount() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelNativeGeometry.from(
                tree(initialCount = "2", inputWidths = "418")
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelNativeGeometry.from(
                tree(initialCount = "2", inputWidths = "[418]")
            )
        }
    }

    @Test
    fun rejectsMissingAndInvalidNativeDimensions() {
        val missing = S5ModelObjectTree.parseUtf8(
            """{"${S5ApiFrameModelPropertyKeys.FRAME_CONFIGURATION}":{}}"""
                .toByteArray()
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelNativeGeometry.from(missing)
        }

        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelNativeGeometry.from(tree(channels = "0"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelNativeGeometry.from(tree(innerCount = "-1"))
        }
    }
}
