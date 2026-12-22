package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidDenseInputFrameBuilderTest {
    @Test
    fun appendsOrderedPrefixPairsBeforeTheFeatureMajorPhonePanel() {
        val frame = S5MegpoidDenseInputFrameBuilder.build(
            positions = 3,
            expectedInputFeatures = 6,
            orderedPrefixPairsInNativeOrder = listOf(
                S5MegpoidDenseInputLanePair(
                    firstLane = floatArrayOf(1f, 2f, 3f),
                    secondLane = floatArrayOf(4f, 5f, 6f)
                ),
                S5MegpoidDenseInputLanePair(
                    firstLane = floatArrayOf(7f, 8f, 9f),
                    secondLane = floatArrayOf(10f, 11f, 12f)
                )
            ),
            phonePanelFeatureWidth = 2,
            phonePanelFeatureMajor = floatArrayOf(
                13f, 14f, 15f,
                16f, 17f, 18f
            )
        )

        assertEquals(6, frame.inputFeatures)
        assertEquals(3, frame.positions)
        assertArrayEquals(
            floatArrayOf(
                1f, 2f, 3f,
                4f, 5f, 6f,
                7f, 8f, 9f,
                10f, 11f, 12f,
                13f, 14f, 15f,
                16f, 17f, 18f
            ),
            frame.copyFeatureMajorValues(),
            0f
        )
        assertArrayEquals(floatArrayOf(13f, 14f, 15f), frame.copyFeaturePlane(4), 0f)
        assertArrayEquals(floatArrayOf(16f, 17f, 18f), frame.copyFeaturePlane(5), 0f)
    }

    @Test
    fun keepsTheFrameDetachedFromSourceAndReturnedArrays() {
        val sourceFirst = floatArrayOf(1f, 2f)
        val panel = floatArrayOf(3f, 4f)
        val frame = S5MegpoidDenseInputFrameBuilder.build(
            positions = 2,
            expectedInputFeatures = 2,
            orderedPrefixPairsInNativeOrder = emptyList(),
            phonePanelFeatureWidth = 1,
            phonePanelFeatureMajor = panel
        )

        sourceFirst[0] = 99f
        panel[0] = 99f
        val copied = frame.copyFeatureMajorValues()
        copied[1] = 99f

        assertArrayEquals(floatArrayOf(3f, 4f), frame.copyFeatureMajorValues(), 0f)
        assertArrayEquals(floatArrayOf(3f, 4f), frame.copyFeaturePlane(0), 0f)
    }

    @Test
    fun rejectsAComposedWidthThatDoesNotMatchTheModelDenseInput() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidDenseInputFrameBuilder.build(
                positions = 3,
                expectedInputFeatures = 5,
                orderedPrefixPairsInNativeOrder = listOf(
                    S5MegpoidDenseInputLanePair(
                        firstLane = floatArrayOf(1f, 2f, 3f),
                        secondLane = floatArrayOf(4f, 5f, 6f)
                    )
                ),
                phonePanelFeatureWidth = 2,
                phonePanelFeatureMajor = FloatArray(6)
            )
        }
    }

    @Test
    fun rejectsAnyPrefixLaneOrPhonePanelWithTheWrongPositionCount() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidDenseInputFrameBuilder.build(
                positions = 3,
                expectedInputFeatures = 4,
                orderedPrefixPairsInNativeOrder = listOf(
                    S5MegpoidDenseInputLanePair(
                        firstLane = floatArrayOf(1f, 2f),
                        secondLane = floatArrayOf(4f, 5f, 6f)
                    )
                ),
                phonePanelFeatureWidth = 2,
                phonePanelFeatureMajor = FloatArray(6)
            )
        }

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidDenseInputFrameBuilder.build(
                positions = 3,
                expectedInputFeatures = 4,
                orderedPrefixPairsInNativeOrder = listOf(
                    S5MegpoidDenseInputLanePair(
                        firstLane = floatArrayOf(1f, 2f, 3f),
                        secondLane = floatArrayOf(4f, 5f, 6f)
                    )
                ),
                phonePanelFeatureWidth = 2,
                phonePanelFeatureMajor = FloatArray(5)
            )
        }
    }

    @Test
    fun rejectsInvalidPositionAndFeaturePlaneAccess() {
        val frame = S5MegpoidDenseInputFrameBuilder.build(
            positions = 2,
            expectedInputFeatures = 1,
            orderedPrefixPairsInNativeOrder = emptyList(),
            phonePanelFeatureWidth = 1,
            phonePanelFeatureMajor = floatArrayOf(1f, 2f)
        )

        assertThrows(IllegalArgumentException::class.java) {
            frame.copyFeaturePlane(1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidDenseInputFrameBuilder.build(
                positions = 0,
                expectedInputFeatures = 1,
                orderedPrefixPairsInNativeOrder = emptyList(),
                phonePanelFeatureWidth = 1,
                phonePanelFeatureMajor = floatArrayOf()
            )
        }
    }
}
