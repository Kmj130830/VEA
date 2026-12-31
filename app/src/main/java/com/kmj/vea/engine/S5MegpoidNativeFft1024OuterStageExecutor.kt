package com.kmj.vea.engine

/**
 * Executes the recovered 1024-point outer schedule from FUN_180081080.
 *
 * Each 256-Float quarter is prepared by the native radix-eight prepass and
 * then dispatched through FUN_1800800C0, whose inner calls are executed by
 * S5MegpoidNativeFft256StageExecutor. This is the staged complex-workspace
 * executor; FUN_180082A30 real-spectrum split/recombination is a separate
 * boundary and is not claimed here.
 */
object S5MegpoidNativeFft1024OuterStageExecutor {
    fun execute(
        work: FloatArray,
        coefficientTable: FloatArray,
        fftSize: Int = 1024
    ): List<S5MegpoidNativeFft1024OuterStageCall> {
        val calls = S5MegpoidNativeFft1024OuterStageCallPlan.build(fftSize)
        preflight(work, coefficientTable, calls)

        for (call in calls) {
            val start = call.workOffsetFloats
            val span = call.nativeLengthArgument!!
            val segment = work.copyOfRange(start, start + span)
            when (call.kernel) {
                S5MegpoidNativeFft1024OuterKernel.FUN_1800803F0 -> {
                    S5MegpoidNativeFftRadixEightPrepass.transformInPlace(
                        stageSize = span,
                        work = segment,
                        coefficientTable = coefficientTable,
                        coefficientOffset = call.coefficientOffsetFromBaseFloats!!
                    )
                    segment.copyInto(work, destinationOffset = start)
                }
                S5MegpoidNativeFft1024OuterKernel.FUN_180080940 -> {
                    S5MegpoidNativeFftRadixEightAlternatePrepass.transformInPlace(
                        stageSize = span,
                        work = segment,
                        coefficientTable = coefficientTable,
                        coefficientOffset = call.coefficientOffsetFromBaseFloats!!
                    )
                    segment.copyInto(work, destinationOffset = start)
                }
                S5MegpoidNativeFft1024OuterKernel.FUN_1800800C0 -> {
                    S5MegpoidNativeFft256StageExecutor.execute(
                        work = segment,
                        coefficientTable = coefficientTable,
                        param2 = call.secondModeArgument!!,
                        coefficientBaseSize = 256
                    )
                    segment.copyInto(work, destinationOffset = start)
                }
            }
        }
        return calls
    }

    private fun preflight(
        work: FloatArray,
        coefficientTable: FloatArray,
        calls: List<S5MegpoidNativeFft1024OuterStageCall>
    ) {
        require(work.size >= 1024) {
            "The native 1024-point staged FFT requires a 1024-Float workspace."
        }
        // All inner 256-point calls reach coefficient offsets 192, 224 and
        // 248; the alternate 16-Float leaf reads through offset +3.
        require(coefficientTable.size >= 252) {
            "The native 1024-point plan requires coefficient entries through Float offset 251."
        }

        for (call in calls) {
            val start = call.workOffsetFloats
            val span = call.nativeLengthArgument!!
            require(start >= 0 && span <= work.size - start) {
                "The native 1024-point FFT workspace is missing the segment at Float offset $start."
            }
            when (call.kernel) {
                S5MegpoidNativeFft1024OuterKernel.FUN_1800803F0 -> {
                    val maxIndex = maxRadixEightCoefficientIndex(span)
                    val offset = call.coefficientOffsetFromBaseFloats!!
                    require(offset <= coefficientTable.size - maxIndex - 1) {
                        "The outer forward radix-eight coefficient window exceeds the native plan."
                    }
                }
                S5MegpoidNativeFft1024OuterKernel.FUN_180080940 -> {
                    val maxIndex = maxAlternateRadixEightCoefficientIndex(span)
                    val offset = call.coefficientOffsetFromBaseFloats!!
                    require(offset <= coefficientTable.size - maxIndex - 1) {
                        "The outer alternate radix-eight coefficient window exceeds the native plan."
                    }
                }
                S5MegpoidNativeFft1024OuterKernel.FUN_1800800C0 -> {
                    require(span == 256 && call.secondModeArgument != null && call.secondModeArgument in 0..1) {
                        "The current native 1024-point model expects 256-Float inner stages with mode 0 or 1."
                    }
                }
            }
        }
    }

    private fun maxRadixEightCoefficientIndex(stageSize: Int): Int {
        val eighth = stageSize ushr 3
        val loopCount = if (eighth > 2) ((eighth - 3) ushr 1) + 1 else 0
        return if (loopCount == 0) 1 else 4 + (loopCount - 1) * 4 + 3
    }

    private fun maxAlternateRadixEightCoefficientIndex(stageSize: Int): Int {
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
