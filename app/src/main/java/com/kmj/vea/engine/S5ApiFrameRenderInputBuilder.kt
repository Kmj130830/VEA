package com.kmj.vea.engine

/**
 * Reproduces FUN_180076080's interpolated pre-stage input assembly.
 *
 * The native function first copies a caller-owned prefix vector into local
 * storage, then appends one frame-width row selected from the parameter-owned
 * history buffer at state +0x14. Negative param8 performs direct selection;
 * non-negative param8 blends row param7 with row int(param8), weighted by
 * param9 clamped to [0,1].
 *
 * This builder deliberately does not execute the optional pre-stage
 * BlockMatrix. Its dimensions are independent native-state values and remain
 * explicit at the operator loader boundary.
 */
object S5ApiFrameRenderInputBuilder {
    /**
     * Uses the exact auxiliary history matrix materialized from the model
     * tree. The history object's frame width is the native state[0x0d] value;
     * the prefix length remains a caller-owned render-context value.
     */
    fun build(
        prefixFeatures: FloatArray,
        parameterHistory: S5ApiFrameParameterHistory,
        frameIndex: Int,
        param8: Float,
        param9: Float
    ): FloatArray {
        require(prefixFeatures.all { it.isFinite() }) {
            "Pre-stage prefix contains a non-finite feature."
        }
        val selected = parameterHistory.selectFromNativeControls(
            firstFrameIndex = frameIndex,
            param8 = param8,
            param9 = param9
        )
        val totalWidth = prefixFeatures.size.toLong() + selected.size.toLong()
        require(totalWidth <= Int.MAX_VALUE.toLong()) {
            "Pre-stage input vector exceeds the supported FloatArray size."
        }
        return FloatArray(totalWidth.toInt()).also { output ->
            prefixFeatures.copyInto(output, destinationOffset = 0)
            selected.copyInto(output, destinationOffset = prefixFeatures.size)
        }
    }

    fun build(
        prefixFeatures: FloatArray,
        historyFrameMajor: FloatArray,
        historyFrameWidth: Int,
        frameIndex: Int,
        param8: Float,
        param9: Float
    ): FloatArray {
        require(prefixFeatures.all { it.isFinite() }) {
            "Pre-stage prefix contains a non-finite feature."
        }
        val historySelection = S5ApiFrameHistoryInterpolator.selectFromNativeControls(
            historyFrameMajor = historyFrameMajor,
            frameWidth = historyFrameWidth,
            firstFrameIndex = frameIndex,
            param8 = param8,
            param9 = param9
        )
        val totalWidth = prefixFeatures.size.toLong() + historySelection.size.toLong()
        require(totalWidth <= Int.MAX_VALUE.toLong()) {
            "Pre-stage input vector exceeds the supported FloatArray size."
        }
        return FloatArray(totalWidth.toInt()).also { output ->
            prefixFeatures.copyInto(output, destinationOffset = 0)
            historySelection.copyInto(output, destinationOffset = prefixFeatures.size)
        }
    }
}
