package com.kmj.vea.engine

/**
 * Executes the recovered 256-Float inner stage in FUN_1800800C0.
 *
 * The call plan supplies native order and Float-element offsets. All workspace
 * and coefficient spans are checked before the first in-place write so a
 * malformed plan/input cannot leave a partially advanced FFT workspace.
 */
object S5MegpoidNativeFft256StageExecutor {
    fun execute(
        work: FloatArray,
        coefficientTable: FloatArray,
        param2: Int,
        coefficientBaseSize: Int = 256
    ): List<S5MegpoidNativeFft256StageCall> {
        val calls = S5MegpoidNativeFft256StageCallPlan.build(
            param2 = param2,
            coefficientBaseSize = coefficientBaseSize
        )
        preflight(work, coefficientTable, calls)

        for (call in calls) {
            val start = call.workOffsetFloats
            val segment = work.copyOfRange(
                start,
                start + call.workspaceSpanFloats
            )
            when (call.kernel) {
                S5MegpoidNativeFft256StageKernel.FUN_1800803F0 -> {
                    S5MegpoidNativeFftRadixEightPrepass.transformInPlace(
                        stageSize = call.nativeLengthArgument!!,
                        work = segment,
                        coefficientTable = coefficientTable,
                        coefficientOffset = call.coefficientOffsetFromBaseFloats
                    )
                }
                S5MegpoidNativeFft256StageKernel.FUN_180080940 -> {
                    S5MegpoidNativeFftRadixEightAlternatePrepass.transformInPlace(
                        stageSize = call.nativeLengthArgument!!,
                        work = segment,
                        coefficientTable = coefficientTable,
                        coefficientOffset = call.coefficientOffsetFromBaseFloats
                    )
                }
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00 -> {
                    S5MegpoidNativeFftSixteenFloatStageKernel.transformInPlace(
                        work = segment,
                        coefficientTable = coefficientTable,
                        coefficientOffset = call.coefficientOffsetFromBaseFloats
                    )
                }
                S5MegpoidNativeFft256StageKernel.FUN_18007DDC0 -> {
                    S5MegpoidNativeFftAlternateSixteenFloatButterfly.transformInPlace(
                        work = segment,
                        coefficientTable = coefficientTable,
                        coefficientOffset = call.coefficientOffsetFromBaseFloats
                    )
                }
            }
            segment.copyInto(work, destinationOffset = start)
        }
        return calls
    }

    private fun preflight(
        work: FloatArray,
        coefficientTable: FloatArray,
        calls: List<S5MegpoidNativeFft256StageCall>
    ) {
        for (call in calls) {
            require(
                call.workOffsetFloats >= 0 &&
                    call.workspaceSpanFloats <= work.size - call.workOffsetFloats
            ) {
                "The 256-point FFT workspace is missing the segment at Float offset ${call.workOffsetFloats}."
            }

            val coefficientOffset = call.coefficientOffsetFromBaseFloats
            when (call.kernel) {
                S5MegpoidNativeFft256StageKernel.FUN_1800803F0 -> {
                    val maxIndex = maxRadixEightCoefficientIndex(call.nativeLengthArgument!!)
                    require(coefficientOffset <= coefficientTable.size - maxIndex - 1) {
                        "The forward radix-eight prepass coefficient window exceeds the native table."
                    }
                }
                S5MegpoidNativeFft256StageKernel.FUN_180080940 -> {
                    val maxIndex = maxAlternateRadixEightCoefficientIndex(call.nativeLengthArgument!!)
                    require(coefficientOffset <= coefficientTable.size - maxIndex - 1) {
                        "The alternate radix-eight prepass coefficient window exceeds the native table."
                    }
                }
                S5MegpoidNativeFft256StageKernel.FUN_18007DB00 -> {
                    require(coefficientOffset <= coefficientTable.size - 2) {
                        "The FUN_18007DB00 coefficient block is incomplete."
                    }
                }
                S5MegpoidNativeFft256StageKernel.FUN_18007DDC0 -> {
                    require(coefficientOffset <= coefficientTable.size - 4) {
                        "The FUN_18007DDC0 coefficient block is incomplete."
                    }
                }
            }
        }
    }

    private fun maxRadixEightCoefficientIndex(stageSize: Int): Int {
        require(stageSize >= 16 && stageSize % 8 == 0)
        val eighth = stageSize ushr 3
        val loopCount = if (eighth > 2) ((eighth - 3) ushr 1) + 1 else 0
        return if (loopCount == 0) 1 else 4 + (loopCount - 1) * 4 + 3
    }

    private fun maxAlternateRadixEightCoefficientIndex(stageSize: Int): Int {
        require(stageSize >= 16 && stageSize % 8 == 0)
        val eighth = stageSize ushr 3
        val quarter = eighth * 2
        val half = eighth * 4
        val loopCount = if (eighth > 2) ((eighth - 3) ushr 1) + 1 else 0
        val finalIndex = quarter + 1
        val interiorIndex = if (loopCount == 0) {
            -1
        } else {
            maxOf(half - 1, 7 + (loopCount - 1) * 4)
        }
        return maxOf(1, finalIndex, interiorIndex)
    }
}
