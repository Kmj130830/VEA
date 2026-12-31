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
    fun projectsThePhonePanelBeforeAppendingItAfterNativePrefixPairs() {
        val shape = S5MegpoidPhonePanelProjectionShape(
            panelWidth = 2,
            positions = 2,
            inputFeatures = 2
        )
        val weights = S5MegpoidPhonePanelHalfProjectionWeights.fromFloat32Rows(
            shape = shape,
            float32Rows = floatArrayOf(
                1f, 0f,
                0f, 1f,
                1f, 1f,
                -1f, 0f
            )
        )

        val frame = S5MegpoidDenseInputFrameBuilder.buildWithHalfProjectedPhonePanel(
            positions = 2,
            expectedInputFeatures = 4,
            orderedPrefixPairsInNativeOrder = listOf(
                S5MegpoidDenseInputLanePair(
                    firstLane = floatArrayOf(11f, 12f),
                    secondLane = floatArrayOf(21f, 22f)
                )
            ),
            projectionWeights = weights,
            activationWorkspace = floatArrayOf(2f, 3f, 0f, 0f, 0f, 0f, 0f, 0f)
        )

        assertEquals(4, frame.inputFeatures)
        assertEquals(2, frame.positions)
        assertArrayEquals(
            floatArrayOf(
                11f, 12f,
                21f, 22f,
                2f, 3f,
                5f, -2f
            ),
            frame.copyFeatureMajorValues(),
            0f
        )
    }

    @Test
    fun composesVsmInterpolatedActivationIntoTheHalfProjectedDenseFrame() {
        val shape = S5MegpoidPhonePanelProjectionShape(
            panelWidth = 2,
            positions = 2,
            inputFeatures = 2
        )
        val projectionWeights = S5MegpoidPhonePanelHalfProjectionWeights.fromFloat32Rows(
            shape = shape,
            float32Rows = floatArrayOf(
                1f, 0f,
                0f, 1f,
                1f, 1f,
                -1f, 0f
            )
        )
        val vsmRecord = S5MegpoidVsmPhonePanelActivationRecord(
            inputFeatures = 2,
            rowValues = floatArrayOf(
                90f, 91f, 92f, 93f, 94f, 95f, 96f,
                2f, 3f,
                6f, 7f
            )
        )

        val frame = S5MegpoidDenseInputFrameBuilder.buildWithVsmActivationRecord(
            positions = 2,
            expectedInputFeatures = 4,
            orderedPrefixPairsInNativeOrder = listOf(
                S5MegpoidDenseInputLanePair(
                    firstLane = floatArrayOf(11f, 12f),
                    secondLane = floatArrayOf(21f, 22f)
                )
            ),
            projectionWeights = projectionWeights,
            activationRecord = vsmRecord,
            blendControlAtFrameState24 = -0.5f
        )

        assertEquals(4, frame.inputFeatures)
        assertEquals(2, frame.positions)
        assertArrayEquals(
            floatArrayOf(
                11f, 12f,
                21f, 22f,
                4f, 5f,
                9f, -4f
            ),
            frame.copyFeatureMajorValues(),
            0f
        )
    }

    @Test
    fun readsTheVsmInterpolationOffsetFromTheNativeFrameStateRecord() {
        val shape = S5MegpoidPhonePanelProjectionShape(
            panelWidth = 1,
            positions = 2,
            inputFeatures = 2
        )
        val weights = S5MegpoidPhonePanelHalfProjectionWeights.fromFloat32Rows(
            shape = shape,
            float32Rows = floatArrayOf(1f, 0f, 0f, 1f)
        )
        val activationRecord = S5MegpoidVsmPhonePanelActivationRecord(
            inputFeatures = 2,
            rowValues = floatArrayOf(
                0f, 0f, 0f, 0f, 0f, 0f, 0f,
                2f, 4f,
                6f, 8f
            )
        )
        val modeThreeFrameArrays = S5MegpoidRegionFrameContextArrays.snapshot(
            pitchContributionCents = floatArrayOf(0f),
            laneAt60 = floatArrayOf(0f),
            laneAt90Words = intArrayOf(0),
            laneAtA8 = floatArrayOf(0f),
            laneAtD8Words = intArrayOf((-0.5f).toRawBits())
        )
        val nonModeThreeFrameArrays = S5MegpoidRegionFrameContextArrays.snapshot(
            pitchContributionCents = floatArrayOf(0f),
            laneAt60 = floatArrayOf(0f),
            laneAt90Words = intArrayOf(0),
            laneAtA8 = floatArrayOf(0f),
            laneAtD8Words = intArrayOf((-0.5f).toRawBits())
        )
        val modeThreeFrameState = S5MegpoidRegionFrameStateBuilder.build(
            baseRecord = ByteArray(S5MegpoidRegionFrameStateBuilder.RECORD_BYTES),
            frameIndex = 0,
            frameArrays = modeThreeFrameArrays,
            pitchOffsetCents = 0f,
            renderMode = 3
        )
        val nonModeThreeFrameState = S5MegpoidRegionFrameStateBuilder.build(
            baseRecord = ByteArray(S5MegpoidRegionFrameStateBuilder.RECORD_BYTES),
            frameIndex = 0,
            frameArrays = nonModeThreeFrameArrays,
            pitchOffsetCents = 0f,
            renderMode = 2
        )

        val modeThreeFrame = S5MegpoidDenseInputFrameBuilder.buildWithVsmFrameStateRecord(
            positions = 2,
            expectedInputFeatures = 1,
            orderedPrefixPairsInNativeOrder = emptyList(),
            projectionWeights = weights,
            activationRecord = activationRecord,
            frameStateRecord = modeThreeFrameState
        )
        val nonModeThreeFrame = S5MegpoidDenseInputFrameBuilder.buildWithVsmFrameStateRecord(
            positions = 2,
            expectedInputFeatures = 1,
            orderedPrefixPairsInNativeOrder = emptyList(),
            projectionWeights = weights,
            activationRecord = activationRecord,
            frameStateRecord = nonModeThreeFrameState
        )

        assertArrayEquals(floatArrayOf(4f, 6f), modeThreeFrame.copyFeatureMajorValues(), 0f)
        assertArrayEquals(floatArrayOf(2f, 4f), nonModeThreeFrame.copyFeatureMajorValues(), 0f)
    }

    @Test
    fun composesRawNativeVsmRowsThroughFilterFrameStateAndPhoneProjection() {
        val shape = S5MegpoidPhonePanelProjectionShape(
            panelWidth = 1,
            positions = 2,
            inputFeatures = 1
        )
        val projectionWeights = S5MegpoidPhonePanelHalfProjectionWeights.fromFloat32Rows(
            shape = shape,
            float32Rows = floatArrayOf(1f, 1f)
        )
        val rowStride = 7 + 2
        val backingRows = FloatArray(2 * rowStride).apply {
            this[7] = 10f
            this[rowStride + 7] = 20f
            // The parent zeroes the backing matrix; Func_133d38ab writes
            // lane A and FUN_1800789f0 fills lane B from the 31-tap window.
        }
        val frameArrays = S5MegpoidRegionFrameContextArrays.snapshot(
            pitchContributionCents = floatArrayOf(0f),
            laneAt60 = floatArrayOf(0f),
            laneAt90Words = intArrayOf(0),
            laneAtA8 = floatArrayOf(0f),
            laneAtD8Words = intArrayOf((-0.5f).toRawBits())
        )
        val frameState = S5MegpoidRegionFrameStateBuilder.build(
            baseRecord = ByteArray(S5MegpoidRegionFrameStateBuilder.RECORD_BYTES),
            frameIndex = 0,
            frameArrays = frameArrays,
            pitchOffsetCents = 0f,
            renderMode = 3
        )

        val frame = S5MegpoidDenseInputFrameBuilder.buildWithNativeVsmBackingRows(
            positions = 2,
            expectedInputFeatures = 1,
            orderedPrefixPairsInNativeOrder = emptyList(),
            projectionWeights = projectionWeights,
            activationFrameCount = 2,
            activationBackingRows = backingRows,
            frameStateRecord = frameState
        )

        // FUN_1800789f0 fills lane B from lane A. The first filtered
        // row is about 17.5978; frame-state +0x24=-0.5 averages it with
        // lane A (10), yielding about 13.7989 for each unit projection row.
        assertArrayEquals(
            floatArrayOf(13.7989f, 13.7989f),
            frame.copyFeatureMajorValues(),
            1.0e-3f
        )
    }

    @Test
    fun keepsTheFrameDetachedFromSourceAndReturnedArrays() {
        val panel = floatArrayOf(3f, 4f)
        val frame = S5MegpoidDenseInputFrameBuilder.build(
            positions = 2,
            expectedInputFeatures = 1,
            orderedPrefixPairsInNativeOrder = emptyList(),
            phonePanelFeatureWidth = 1,
            phonePanelFeatureMajor = panel
        )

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

    @Test
    fun deinterleavesOrderedPartRecordsAppliesNativeScaleAndAppendsTrailingPair() {
        val frame = S5MegpoidDenseInputFrameBuilder.buildFromInterleavedPartRecords(
            positions = 2,
            expectedInputFeatures = 7,
            orderedPartRecords = listOf(
                S5MegpoidInterleavedDenseInputPartRecord(
                    floatArrayOf(1f, 10f, 2f, 20f)
                ),
                S5MegpoidInterleavedDenseInputPartRecord(
                    floatArrayOf(3f, 30f, 4f, 40f)
                )
            ),
            partLaneScaleEnabled = true,
            nativePartLaneScale = 0.5f,
            trailingPrefixPairsInNativeOrder = listOf(
                S5MegpoidDenseInputLanePair(
                    firstLane = floatArrayOf(7f, 8f),
                    secondLane = floatArrayOf(70f, 80f)
                )
            ),
            phonePanelFeatureWidth = 1,
            phonePanelFeatureMajor = floatArrayOf(100f, 200f)
        )

        assertArrayEquals(
            floatArrayOf(
                0.5f, 1f,
                5f, 10f,
                1.5f, 2f,
                15f, 20f,
                7f, 8f,
                70f, 80f,
                100f, 200f
            ),
            frame.copyFeatureMajorValues(),
            0f
        )
    }

    @Test
    fun usesUnitScaleWhenTheNativePartScaleFlagIsDisabled() {
        val frame = S5MegpoidDenseInputFrameBuilder.buildFromInterleavedPartRecords(
            positions = 2,
            expectedInputFeatures = 3,
            orderedPartRecords = listOf(
                S5MegpoidInterleavedDenseInputPartRecord(
                    floatArrayOf(2f, 20f, 4f, 40f)
                )
            ),
            partLaneScaleEnabled = false,
            nativePartLaneScale = 0.25f,
            phonePanelFeatureWidth = 1,
            phonePanelFeatureMajor = floatArrayOf(1f, 1f)
        )

        assertArrayEquals(
            floatArrayOf(2f, 4f, 20f, 40f, 1f, 1f),
            frame.copyFeatureMajorValues(),
            0f
        )
    }

    @Test
    fun rejectsMalformedPartRecordsAndNonFiniteEnabledScale() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidDenseInputFrameBuilder.buildFromInterleavedPartRecords(
                positions = 2,
                expectedInputFeatures = 3,
                orderedPartRecords = listOf(
                    S5MegpoidInterleavedDenseInputPartRecord(floatArrayOf(1f, 2f, 3f))
                ),
                partLaneScaleEnabled = false,
                nativePartLaneScale = 1f,
                phonePanelFeatureWidth = 1,
                phonePanelFeatureMajor = FloatArray(2)
            )
        }

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidDenseInputFrameBuilder.buildFromInterleavedPartRecords(
                positions = 2,
                expectedInputFeatures = 3,
                orderedPartRecords = listOf(
                    S5MegpoidInterleavedDenseInputPartRecord(floatArrayOf(1f, 2f, 3f, 4f))
                ),
                partLaneScaleEnabled = true,
                nativePartLaneScale = Float.NaN,
                phonePanelFeatureWidth = 1,
                phonePanelFeatureMajor = FloatArray(2)
            )
        }
    }
}
