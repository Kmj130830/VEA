package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiFrameModelNativeGeometryTest {
    private class FixedIntegerDecoder(
        private val values: IntArray
    ) : S5TypedTensorDecoder {
        override fun decodeFloatArray(encoded: String): FloatArray =
            throw UnsupportedOperationException("This fixture contains only *S32 values.")

        override fun decodeInt32Array(encoded: String): IntArray {
            require(encoded.startsWith("*S32"))
            return values.copyOf()
        }
    }

    private fun tree(
        initialCount: String = "1",
        inputWidths: String = "418",
        channels: String = "64",
        innerCount: String = "3",
        outputWidth: String = "128",
        stageCount: Int = 9,
        stageDelays: String = "[1,2,4,8,1,2,4,8,1]"
    ): S5ModelObjectTree {
        val keys = S5ApiFrameModelPropertyKeys
        val geometry = S5ApiFrameModelNativeGeometry
        val stages = List(stageCount) { "{}" }.joinToString(",")
        val json = """
            {
              "${keys.FRAME_CONFIGURATION}": {
                "${geometry.INITIAL_OPERATOR_COUNT_KEY}": $initialCount,
                "${geometry.INITIAL_INPUT_FEATURE_WIDTHS_KEY}": $inputWidths,
                "${geometry.CHANNEL_COUNT_KEY}": $channels,
                "${geometry.INNER_OPERATOR_COUNT_KEY}": $innerCount,
                "${geometry.STAGE_DELAY_STEPS_KEY}": $stageDelays,
                "${keys.FINAL_OUTPUT_VECTOR_WIDTH}": $outputWidth
              },
              "${keys.STAGE_OBJECT_ARRAY}": [$stages]
            }
        """.trimIndent()
        return S5ModelObjectTree.parseUtf8(json.toByteArray())
    }

    @Test
    fun readsTheRecoveredMegpoidMatrixGeometryAndPerStageDelays() {
        val geometry = S5ApiFrameModelNativeGeometry.from(tree())

        assertEquals(1, geometry.initialOperatorCount)
        assertEquals(listOf(418), geometry.initialInputFeatureWidths)
        assertEquals(64, geometry.channelCount)
        assertEquals(3, geometry.innerOperatorCount)
        assertEquals(414, geometry.timedPhoneEventFeatureWidth)
        assertEquals(listOf(1, 2, 4, 8, 1, 2, 4, 8, 1), geometry.stageDelaySteps)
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
    fun buildsNativeHistoryRingsFromPerStageDelaySteps() {
        val layout = S5ApiFrameModelNativeGeometry.from(tree())
            .createHistoryWorkspaceLayout()

        assertEquals(9, layout.stageCount)
        assertEquals(1, layout.initialOperatorCount)
        assertEquals(3, layout.stageInnerOperatorCount)
        assertEquals(
            listOf(1, 2, 4, 8, 1, 2, 4, 8, 1),
            layout.copyStageDelaySteps().toList()
        )
        assertEquals(418, layout.ringSpecs[0].elementCount)
        assertEquals(424, layout.ringSpecs[0].slotStride)
        assertEquals(1, layout.ringSpecs[0].historySlots)
        assertEquals(
            listOf(4, 8, 16, 32, 4, 8, 16, 32, 4),
            layout.ringSpecs.drop(1).map { it.historySlots }
        )
        assertTrue(layout.ringSpecs.drop(1).all {
            it.elementCount == 64 && it.slotStride == 64
        })
    }

    @Test
    fun rejectsTimedPhoneWidthWhenTheInputCannotContainTheFourValueSuffix() {
        val tooNarrow = S5ApiFrameModelNativeGeometry.from(
            tree(inputWidths = "3")
        )
        assertThrows(IllegalArgumentException::class.java) {
            tooNarrow.timedPhoneEventFeatureWidth
        }

        val heterogeneous = S5ApiFrameModelNativeGeometry.from(
            tree(initialCount = "2", inputWidths = "[418,420]")
        )
        assertThrows(IllegalArgumentException::class.java) {
            heterogeneous.timedPhoneEventFeatureWidth
        }
    }

    @Test
    fun readsPackedS32StageDelayVectorThroughTheNativeDecoder() {
        val geometry = S5ApiFrameModelNativeGeometry.from(
            tree(stageDelays = "\"*S32packed\""),
            FixedIntegerDecoder(intArrayOf(1, 2, 4, 8, 1, 2, 4, 8, 1))
        )
        assertEquals(listOf(1, 2, 4, 8, 1, 2, 4, 8, 1), geometry.stageDelaySteps)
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
    fun rejectsStageDelayVectorLengthThatDoesNotMatchStageArray() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelNativeGeometry.from(
                tree(stageCount = 9, stageDelays = "[1,2,4]")
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelNativeGeometry.from(
                tree(stageCount = 9, stageDelays = "\"*S32packed\""),
                FixedIntegerDecoder(intArrayOf(1, 2, 4))
            )
        }
    }

    @Test
    fun rejectsNegativeStageDelayValues() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelNativeGeometry.from(
                tree(stageDelays = "[1,2,-1,8,1,2,4,8,1]")
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelNativeGeometry.from(
                tree(stageDelays = "\"*S32packed\""),
                FixedIntegerDecoder(intArrayOf(1, 2, -1, 8, 1, 2, 4, 8, 1))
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
