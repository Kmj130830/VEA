package com.kmj.vea.engine

/**
 * Bridges one BlockMatrix vector operation into the stateful frame-stage
 * operator callback shapes.
 *
 * FUN_180076080 invokes its inner and intermediate operators through
 * BlockMatrix vtable +0x30. Those kernels accumulate into an output vector;
 * this adapter performs the equivalent accumulation into the stage's
 * 2*C scratch buffer. It requires the complete scratch width, never truncates.
 */
object S5ApiFrameBlockMatrixStageAdapters {
    fun inner(
        operator: S5ApiFrameVectorOperator
    ): S5ApiFrameStageInnerOperator =
        S5ApiFrameStageInnerOperator { delayedHistoryFrame, scratch ->
            require(operator.outputFeatures == scratch.size) {
                "BlockMatrix inner operator output width must match the complete 2*C stage scratch."
            }
            val projected = operator.project(delayedHistoryFrame)
            require(projected.size == scratch.size) {
                "BlockMatrix inner operator returned an unexpected stage scratch width."
            }
            for (index in scratch.indices) scratch[index] += projected[index]
            require(scratch.all { it.isFinite() }) {
                "BlockMatrix inner operator accumulation produced a non-finite value."
            }
        }

    fun intermediate(
        operator: S5ApiFrameVectorOperator
    ): S5ApiFrameStageIntermediateOperator =
        S5ApiFrameStageIntermediateOperator { intermediateInput, scratch ->
            require(operator.outputFeatures == scratch.size) {
                "BlockMatrix intermediate output width must match the complete 2*C stage scratch."
            }
            val projected = operator.project(intermediateInput)
            require(projected.size == scratch.size) {
                "BlockMatrix intermediate operator returned an unexpected stage scratch width."
            }
            for (index in scratch.indices) scratch[index] += projected[index]
            require(scratch.all { it.isFinite() }) {
                "BlockMatrix intermediate accumulation produced a non-finite value."
            }
        }
}
