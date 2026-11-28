package com.kmj.vea.engine

/**
 * Adds one native-selected side-input row to an existing S5API frame-stage
 * scratch vector.
 *
 * FUN_180076080 computes the source address as:
 *
 *   base + (rowIndex * rowStrideElements + featureIndex) * sizeof(float)
 *
 * and adds exactly destination.size values to the scratch vector. The source
 * row may be part of a wider/padded matrix, so rowStrideElements can exceed
 * the number of features consumed by this stage.
 *
 * This helper operates on already-owned Kotlin arrays. It does not dereference
 * the x64 pointer values retained by S5ApiX64FrameSideInputDescriptorSnapshot.
 */
object S5ApiFrameSideInputAccumulator {
    /**
     * Adds [destination.size] elements from the selected source row.
     *
     * Validation is completed before mutating [destination], so invalid input
     * or a floating-point overflow cannot leave a partially accumulated row.
     */
    fun addSelectedRow(
        destination: FloatArray,
        sourceRows: FloatArray,
        rowIndex: Int,
        rowStrideElements: Int
    ) {
        require(destination.isNotEmpty()) {
            "A frame side-input destination must contain at least one feature."
        }
        require(sourceRows.isNotEmpty()) {
            "Frame side-input source storage is empty."
        }
        require(rowIndex >= 0) { "Frame side-input row index must be non-negative." }
        require(rowStrideElements >= destination.size) {
            "Frame side-input row stride must be at least the consumed feature width."
        }
        require(destination.all { it.isFinite() }) {
            "Frame side-input destination contains a non-finite value."
        }

        val sourceStart = rowIndex.toLong() * rowStrideElements.toLong()
        val sourceEnd = sourceStart + destination.size.toLong()
        require(sourceStart >= 0L && sourceEnd <= sourceRows.size.toLong()) {
            "Selected frame side-input row exceeds the supplied source storage."
        }

        val start = sourceStart.toInt()
        for (featureIndex in destination.indices) {
            val sourceValue = sourceRows[start + featureIndex]
            require(sourceValue.isFinite()) {
                "Selected frame side-input row contains a non-finite value."
            }
            require((destination[featureIndex] + sourceValue).isFinite()) {
                "Frame side-input accumulation would produce a non-finite value."
            }
        }

        for (featureIndex in destination.indices) {
            destination[featureIndex] += sourceRows[start + featureIndex]
        }
    }
}
