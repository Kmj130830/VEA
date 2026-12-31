package com.kmj.vea.engine

/**
 * Native VSM-to-S5API activation record consumed by Func_92864e29.
 *
 * The record layout recovered from Func_34c88d60 / Func_92864e29 is:
 * [7 scalar/header floats][K activation values][K alternate activation values].
 * K is the native feature width; the total row stride is 7 + 2*K floats.
 * When the VSM provider supplies multiple rows, Func_92864e29 starts at
 * the base pointer and reads the first row's two K-wide lanes. This snapshot
 * therefore retains only that first row from a possibly larger backing array.
 *
 * Func_92864e29 interpolates the two K-wide lanes using the frame-state float
 * at offset +0x24:
 *   activation[i] = (laneA[i] - laneB[i]) * (blendControl + 1) + laneB[i]
 */
class S5MegpoidVsmPhonePanelActivationRecord(
    val inputFeatures: Int,
    rowValues: FloatArray
) {
    private val values: FloatArray = copyFirstNativeRow(inputFeatures, rowValues)

    val rowStride: Int
        get() = values.size

    /**
     * Returns the K-wide activation vector assembled by Func_92864e29.
     * The arithmetic order mirrors the native scalar tail path.
     */
    fun copyInterpolatedActivation(blendControlAtFrameState24: Float): FloatArray {
        val factor = blendControlAtFrameState24 + 1.0f
        val firstLaneOffset = HEADER_FLOATS
        val secondLaneOffset = HEADER_FLOATS + inputFeatures
        return FloatArray(inputFeatures) { index ->
            val first = values[firstLaneOffset + index]
            val second = values[secondLaneOffset + index]
            (first - second) * factor + second
        }
    }

    /**
     * Converts the native K-wide result into the rounded-up workspace read by
     * FUN_180131220. Native model setup resizes the +0x1a8 Float vector to
     * roundUp(K, 8) using a zero fill value; Func_1800c7ad0 then overwrites
     * only K entries, so the remaining padded tail stays zero unless an
     * explicit alternative is supplied for controlled reference experiments.
     */
    fun copyPaddedActivationWorkspace(
        blendControlAtFrameState24: Float,
        paddedTail: FloatArray = FloatArray(paddedInputFeatures - inputFeatures)
    ): FloatArray {
        require(paddedTail.size == paddedInputFeatures - inputFeatures) {
            "Padded activation tail must contain roundUp(K, 8) - K floats."
        }
        val activation = copyInterpolatedActivation(blendControlAtFrameState24)
        return FloatArray(paddedInputFeatures).also { output ->
            activation.copyInto(output, destinationOffset = 0)
            paddedTail.copyInto(output, destinationOffset = inputFeatures)
        }
    }

    val paddedInputFeatures: Int
        get() = ((inputFeatures.toLong() + 7L) / 8L * 8L).also {
            require(it <= Int.MAX_VALUE.toLong()) {
                "Padded activation width exceeds the supported FloatArray size."
            }
        }.toInt()

    fun copyRowValues(): FloatArray = values.copyOf()

    companion object {
        const val HEADER_FLOATS = 7

        /**
         * Reconstructs the provider-side Func_133d38ab row post-processing
         * from a caller-populated backing matrix:
         *   1. apply FUN_1800789f0 to the first K-wide lane, in place and in
         *      ascending row order;
         *   2. snapshot the first 7 + 2*K row for Func_92864e29 consumption.
         *
         * This accepts the already populated header/lane values; it does not
         * recreate the event-to-lane producer inside Func_133d38ab.
         */
        fun fromNativeRegionBackingRows(
            inputFeatures: Int,
            frameCount: Int,
            backingRows: FloatArray
        ): S5MegpoidVsmPhonePanelActivationRecord {
            val rowStride = checkedRowStride(inputFeatures)
            val filteredRows = backingRows.copyOf()
            S5MegpoidVsmActivationLaneFilterReference.filterFirstLaneInPlace(
                backingRows = filteredRows,
                frameCount = frameCount,
                rowStride = rowStride,
                laneWidth = inputFeatures
            )
            return S5MegpoidVsmPhonePanelActivationRecord(inputFeatures, filteredRows)
        }

        private fun copyFirstNativeRow(inputFeatures: Int, rowValues: FloatArray): FloatArray {
            val stride = checkedRowStride(inputFeatures)
            require(rowValues.size >= stride) {
                "Native VSM activation buffer must contain at least the first 7 + 2*K row."
            }
            // Func_92864e29 indexes from the original base pointer and consumes
            // exactly the first row; later records must not leak into this view.
            return rowValues.copyOfRange(0, stride)
        }

        private fun checkedRowStride(inputFeatures: Int): Int {
            require(inputFeatures > 0) {
                "Native VTB2 activation feature width must be positive."
            }
            val stride = HEADER_FLOATS.toLong() + inputFeatures.toLong() * 2L
            require(stride <= Int.MAX_VALUE.toLong()) {
                "Native VSM activation row exceeds the supported FloatArray size."
            }
            return stride.toInt()
        }
    }
}
