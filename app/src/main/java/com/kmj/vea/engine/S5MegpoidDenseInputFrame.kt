package com.kmj.vea.engine

/**
 * Two adjacent one-dimensional feature lanes emitted together by the native
 * VTB2 input staging path. The values are already position-major within each
 * lane: each array contains exactly one value per sequence position.
 *
 * The names of the native lane sources are intentionally not assigned here.
 * The caller must provide the pairs in the exact order selected by the
 * render-state branch, after applying any native per-lane scaling/gating.
 */
data class S5MegpoidDenseInputLanePair(
    val firstLane: FloatArray,
    val secondLane: FloatArray
)

/**
 * One VTB2 +0xD0E part record's interleaved float payload.
 *
 * Native FUN_1800c7ad0 reads one float pointer from each 0x18-byte record and
 * deinterleaves [lane0(position0), lane1(position0), lane0(position1),
 * lane1(position1), ...] into two contiguous feature lanes.
 */
class S5MegpoidInterleavedDenseInputPartRecord(interleavedValues: FloatArray) {
    private val values = interleavedValues.copyOf()

    internal fun splitToLanePair(
        positions: Int,
        scale: Float
    ): S5MegpoidDenseInputLanePair {
        require(positions > 0) { "Part-record position count must be positive." }
        require(scale.isFinite()) { "Native per-part lane scale must be finite." }
        val expectedValues = positions.toLong() * 2L
        require(expectedValues <= Int.MAX_VALUE.toLong() &&
            values.size.toLong() == expectedValues) {
            "A VTB2 part record must contain exactly two interleaved lanes per position."
        }

        val firstLane = FloatArray(positions)
        val secondLane = FloatArray(positions)
        for (position in 0 until positions) {
            val interleavedOffset = position * 2
            firstLane[position] = values[interleavedOffset] * scale
            secondLane[position] = values[interleavedOffset + 1] * scale
        }
        return S5MegpoidDenseInputLanePair(firstLane, secondLane)
    }
}

/**
 * Immutable snapshot of the complete VTB2 Dense input in native GEMM layout:
 * [inputFeature][sequencePosition].
 */
class S5MegpoidDenseInputFrame private constructor(
    val inputFeatures: Int,
    val positions: Int,
    featureMajorValues: FloatArray
) {
    private val values = featureMajorValues.copyOf()

    init {
        require(inputFeatures > 0 && positions > 0)
        require(values.size.toLong() == inputFeatures.toLong() * positions.toLong()) {
            "Dense input storage must contain inputFeatures * positions values."
        }
    }

    /** Returns a detached [inputFeature][position] array for the Dense stage. */
    fun copyFeatureMajorValues(): FloatArray = values.copyOf()

    /** Copies one complete feature plane in sequence-position order. */
    fun copyFeaturePlane(featureIndex: Int): FloatArray {
        require(featureIndex in 0 until inputFeatures)
        val start = featureIndex * positions
        return values.copyOfRange(start, start + positions)
    }

    companion object {
        internal fun fromFeatureMajorValues(
            inputFeatures: Int,
            positions: Int,
            values: FloatArray
        ): S5MegpoidDenseInputFrame =
            S5MegpoidDenseInputFrame(inputFeatures, positions, values)
    }
}

/**
 * Concatenates already prepared native prefix lanes followed by the complete
 * phone feature panel. It deliberately does not calculate any lane values,
 * select optional flags, apply carrier scaling, or transpose the phone panel.
 *
 * [orderedPrefixPairsInNativeOrder] must reflect the source renderer branch:
 * - param[0xd00] < 2: base pair, then the optional param[0x14] pair, then
 *   the optional render-root +0x3412 pair;
 * - param[0xd00] >= 2: each 0x18-byte record's pair in vector order, then
 *   the optional +0x3412 pair.
 *
 * [phonePanelFeatureMajor] must already be laid out as
 * [phoneFeature][sequencePosition], matching the raw contiguous panel that
 * FUN_1800c7ad0 copies into the final Dense input buffer.
 */
object S5MegpoidDenseInputFrameBuilder {
    /**
     * Runs the recovered half-float phone-panel projection, then appends its
     * output after all native prefix lane pairs. This composes the two known
     * input transformations without guessing where projection weights or
     * frame activations are produced.
     */
    fun buildWithHalfProjectedPhonePanel(
        positions: Int,
        expectedInputFeatures: Int,
        orderedPrefixPairsInNativeOrder: List<S5MegpoidDenseInputLanePair>,
        projectionWeights: S5MegpoidPhonePanelHalfProjectionWeights,
        activationWorkspace: FloatArray,
        additiveLaneEnabled: Boolean = false,
        additiveLane: FloatArray? = null,
        tanhEnabled: Boolean = false
    ): S5MegpoidDenseInputFrame {
        require(projectionWeights.shape.positions == positions) {
            "Phone-panel projection positions do not match the VTB2 Dense input frame."
        }
        val phonePanelFeatureMajor = S5MegpoidPhonePanelProjectionReference.project(
            weights = projectionWeights,
            activationWorkspace = activationWorkspace,
            additiveLaneEnabled = additiveLaneEnabled,
            additiveLane = additiveLane,
            tanhEnabled = tanhEnabled
        )
        return build(
            positions = positions,
            expectedInputFeatures = expectedInputFeatures,
            orderedPrefixPairsInNativeOrder = orderedPrefixPairsInNativeOrder,
            phonePanelFeatureWidth = projectionWeights.shape.panelWidth,
            phonePanelFeatureMajor = phonePanelFeatureMajor
        )
    }

    /**
     * Extracts the per-frame VSM activation lanes, applies the native
     * frame-state +0x24 interpolation, pads the K-wide result for the
     * half-float projection kernel, and appends the projected phone panel
     * after the ordered prefix lanes.
     */
    fun buildWithVsmActivationRecord(
        positions: Int,
        expectedInputFeatures: Int,
        orderedPrefixPairsInNativeOrder: List<S5MegpoidDenseInputLanePair>,
        projectionWeights: S5MegpoidPhonePanelHalfProjectionWeights,
        activationRecord: S5MegpoidVsmPhonePanelActivationRecord,
        blendControlAtFrameState24: Float,
        paddedActivationTail: FloatArray =
            FloatArray(projectionWeights.shape.paddedInputFeatures - activationRecord.inputFeatures),
        additiveLaneEnabled: Boolean = false,
        additiveLane: FloatArray? = null,
        tanhEnabled: Boolean = false
    ): S5MegpoidDenseInputFrame {
        require(activationRecord.inputFeatures == projectionWeights.shape.inputFeatures) {
            "VSM activation width does not match the loaded phone-panel projection K."
        }
        require(paddedActivationTail.size ==
            projectionWeights.shape.paddedInputFeatures - activationRecord.inputFeatures) {
            "VSM activation padding does not match the projection's rounded K."
        }
        val activationWorkspace = activationRecord.copyPaddedActivationWorkspace(
            blendControlAtFrameState24 = blendControlAtFrameState24,
            paddedTail = paddedActivationTail
        )
        return buildWithHalfProjectedPhonePanel(
            positions = positions,
            expectedInputFeatures = expectedInputFeatures,
            orderedPrefixPairsInNativeOrder = orderedPrefixPairsInNativeOrder,
            projectionWeights = projectionWeights,
            activationWorkspace = activationWorkspace,
            additiveLaneEnabled = additiveLaneEnabled,
            additiveLane = additiveLane,
            tanhEnabled = tanhEnabled
        )
    }

    /**
     * Full VSM region-buffer route:
     * 1. reproduce FUN_1800789f0 on the first K-wide lane of the provider's
     *    row-major 7+2K activation backing buffer;
     * 2. snapshot the first filtered row;
     * 3. interpolate its two lanes using the frame-state +0x24 word;
     * 4. run the half-float phone-panel projection and append it after the
     *    ordered prefix pairs.
     */
    fun buildWithNativeVsmBackingRows(
        positions: Int,
        expectedInputFeatures: Int,
        orderedPrefixPairsInNativeOrder: List<S5MegpoidDenseInputLanePair>,
        projectionWeights: S5MegpoidPhonePanelHalfProjectionWeights,
        activationFrameCount: Int,
        activationBackingRows: FloatArray,
        frameStateRecord: ByteArray,
        paddedActivationTail: FloatArray =
            FloatArray(projectionWeights.shape.paddedInputFeatures - projectionWeights.shape.inputFeatures),
        additiveLaneEnabled: Boolean = false,
        additiveLane: FloatArray? = null,
        tanhEnabled: Boolean = false
    ): S5MegpoidDenseInputFrame {
        val activationRecord = S5MegpoidVsmPhonePanelActivationRecord.fromNativeRegionBackingRows(
            inputFeatures = projectionWeights.shape.inputFeatures,
            frameCount = activationFrameCount,
            backingRows = activationBackingRows
        )
        return buildWithVsmFrameStateRecord(
            positions = positions,
            expectedInputFeatures = expectedInputFeatures,
            orderedPrefixPairsInNativeOrder = orderedPrefixPairsInNativeOrder,
            projectionWeights = projectionWeights,
            activationRecord = activationRecord,
            frameStateRecord = frameStateRecord,
            paddedActivationTail = paddedActivationTail,
            additiveLaneEnabled = additiveLaneEnabled,
            additiveLane = additiveLane,
            tanhEnabled = tanhEnabled
        )
    }

    /**
     * Canonical VSM callback entry: obtains the interpolation offset from
     * the actual 0x28-byte frame-state record at +0x24. The region callback
     * writes that field from S5RendererContext +0xd8 only in render mode 3;
     * other modes write zero.
     */
    fun buildWithVsmFrameStateRecord(
        positions: Int,
        expectedInputFeatures: Int,
        orderedPrefixPairsInNativeOrder: List<S5MegpoidDenseInputLanePair>,
        projectionWeights: S5MegpoidPhonePanelHalfProjectionWeights,
        activationRecord: S5MegpoidVsmPhonePanelActivationRecord,
        frameStateRecord: ByteArray,
        paddedActivationTail: FloatArray =
            FloatArray(projectionWeights.shape.paddedInputFeatures - activationRecord.inputFeatures),
        additiveLaneEnabled: Boolean = false,
        additiveLane: FloatArray? = null,
        tanhEnabled: Boolean = false
    ): S5MegpoidDenseInputFrame {
        val frameState = S5MegpoidFrameStatePitchSnapshot(frameStateRecord)
        return buildWithVsmActivationRecord(
            positions = positions,
            expectedInputFeatures = expectedInputFeatures,
            orderedPrefixPairsInNativeOrder = orderedPrefixPairsInNativeOrder,
            projectionWeights = projectionWeights,
            activationRecord = activationRecord,
            blendControlAtFrameState24 = frameState.interpolationOffset24,
            paddedActivationTail = paddedActivationTail,
            additiveLaneEnabled = additiveLaneEnabled,
            additiveLane = additiveLane,
            tanhEnabled = tanhEnabled
        )
    }

    /**
     * Builds the native param[0xd00] >= 2 input branch.
     *
     * Each part record contributes two lanes in vector order. Native c7ad0
     * multiplies each lane by 1.0 unless the root +0xd5b scale flag is enabled;
     * when enabled, it uses the root +0xdaa scalar. Any optional +0x3412 lane
     * pair follows all part records, and the +0x4b8 phone panel remains last.
     */
    fun buildFromInterleavedPartRecords(
        positions: Int,
        expectedInputFeatures: Int,
        orderedPartRecords: List<S5MegpoidInterleavedDenseInputPartRecord>,
        partLaneScaleEnabled: Boolean,
        nativePartLaneScale: Float,
        trailingPrefixPairsInNativeOrder: List<S5MegpoidDenseInputLanePair> = emptyList(),
        phonePanelFeatureWidth: Int,
        phonePanelFeatureMajor: FloatArray
    ): S5MegpoidDenseInputFrame {
        val scale = if (partLaneScaleEnabled) nativePartLaneScale else 1.0f
        require(scale.isFinite()) {
            "Enabled native per-part lane scaling must use a finite scalar."
        }
        val orderedPairs = ArrayList<S5MegpoidDenseInputLanePair>(
            orderedPartRecords.size + trailingPrefixPairsInNativeOrder.size
        )
        for ((recordIndex, record) in orderedPartRecords.withIndex()) {
            try {
                orderedPairs += record.splitToLanePair(positions, scale)
            } catch (failure: IllegalArgumentException) {
                throw IllegalArgumentException(
                    "Invalid VTB2 part record $recordIndex: ${failure.message}",
                    failure
                )
            }
        }
        orderedPairs.addAll(trailingPrefixPairsInNativeOrder)
        return build(
            positions = positions,
            expectedInputFeatures = expectedInputFeatures,
            orderedPrefixPairsInNativeOrder = orderedPairs,
            phonePanelFeatureWidth = phonePanelFeatureWidth,
            phonePanelFeatureMajor = phonePanelFeatureMajor
        )
    }

    fun build(
        positions: Int,
        expectedInputFeatures: Int,
        orderedPrefixPairsInNativeOrder: List<S5MegpoidDenseInputLanePair>,
        phonePanelFeatureWidth: Int,
        phonePanelFeatureMajor: FloatArray
    ): S5MegpoidDenseInputFrame {
        require(positions > 0) { "Dense input position count must be positive." }
        require(expectedInputFeatures > 0) { "Dense input feature count must be positive." }
        require(phonePanelFeatureWidth > 0) {
            "The phone panel must contain at least one feature plane."
        }

        val prefixLaneCount = orderedPrefixPairsInNativeOrder.size.toLong() * 2L
        val composedFeatures = prefixLaneCount + phonePanelFeatureWidth.toLong()
        require(composedFeatures == expectedInputFeatures.toLong()) {
            "Native Dense input requires $expectedInputFeatures features, but the supplied " +
                "prefix pairs and phone panel provide $composedFeatures."
        }

        val expectedPanelValues = phonePanelFeatureWidth.toLong() * positions.toLong()
        require(expectedPanelValues <= Int.MAX_VALUE.toLong() &&
            phonePanelFeatureMajor.size.toLong() == expectedPanelValues) {
            "Phone panel must contain phonePanelFeatureWidth * positions values in feature-major order."
        }

        val totalValues = expectedInputFeatures.toLong() * positions.toLong()
        require(totalValues <= Int.MAX_VALUE.toLong()) {
            "Dense input exceeds the supported FloatArray size."
        }

        val denseInput = FloatArray(totalValues.toInt())
        var featureOffset = 0
        for ((pairIndex, pair) in orderedPrefixPairsInNativeOrder.withIndex()) {
            require(pair.firstLane.size == positions) {
                "Prefix pair $pairIndex first lane must contain $positions positions."
            }
            require(pair.secondLane.size == positions) {
                "Prefix pair $pairIndex second lane must contain $positions positions."
            }
            pair.firstLane.copyInto(denseInput, featureOffset * positions)
            featureOffset++
            pair.secondLane.copyInto(denseInput, featureOffset * positions)
            featureOffset++
        }

        phonePanelFeatureMajor.copyInto(denseInput, featureOffset * positions)
        featureOffset += phonePanelFeatureWidth
        check(featureOffset == expectedInputFeatures) {
            "Dense input feature assembly did not fill the model-selected feature width."
        }

        return S5MegpoidDenseInputFrame.fromFeatureMajorValues(
            inputFeatures = expectedInputFeatures,
            positions = positions,
            values = denseInput
        )
    }
}
