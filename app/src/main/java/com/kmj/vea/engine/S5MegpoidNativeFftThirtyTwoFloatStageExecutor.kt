package com.kmj.vea.engine

/**
 * Executes only the FUN_18007E820 calls described by the recovered
 * 128-/512-point parent-stage routing. Other FFT kernels in the parent
 * functions remain outside this executor.
 *
 * A 32-value scratch slice is used for each invocation because the leaf
 * kernel API accepts a zero-based 32-Float window. Results are copied back
 * to the original workspace at the exact native byte-derived offset.
 */
object S5MegpoidNativeFftThirtyTwoFloatStageExecutor {
    fun execute(
        work: FloatArray,
        coefficientTable: FloatArray,
        fftSize: Int,
        param2: Int? = null
    ): List<S5MegpoidNativeFftThirtyTwoFloatStageCall> {
        val calls = S5MegpoidNativeFftThirtyTwoFloatStagePlan.build(
            fftSize = fftSize,
            param2 = param2
        )

        // Validate every referenced range before mutating the workspace.
        for (call in calls) {
            val start = call.workOffsetFloats
            require(start >= 0 && start <= work.size - 32) {
                "Workspace does not contain the complete 32-Float segment at offset $start."
            }
            val coefficientOffset = call.coefficientOffsetFloats
            require(
                coefficientOffset >= 0 &&
                    coefficientOffset <= coefficientTable.size - 10
            ) {
                "Coefficient table does not contain the native block at offset $coefficientOffset."
            }
        }

        for (call in calls) {
            val start = call.workOffsetFloats
            val end = start + 32
            val segment = work.copyOfRange(start, end)
            S5MegpoidNativeFftThirtyTwoFloatStageKernel.transformInPlace(
                work = segment,
                coefficientTable = coefficientTable,
                coefficientOffset = call.coefficientOffsetFloats
            )
            segment.copyInto(work, destinationOffset = start)
        }
        return calls
    }
}
