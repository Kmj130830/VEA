package com.kmj.vea.engine

/**
 * 1024-point selector-4 else branch of FUN_18007C1C0.
 *
 * Native C1C0 computes:
 *   quarter selector: N >> 2 = 256 -> 64 -> 16 -> 4
 *   local_res8 = 8, iVar18 = 32, param_1 = 512
 *
 * Since selector 4 is not 8, the large else branch executes. It performs
 * schedule-driven complex-pair exchanges while toggling the sign bit of
 * imaginary lanes. Offsets below are Float-element indices (not bytes).
 */
object S5MegpoidNativeFftReverseDirectionPostStage1024 {
    private data class ComplexSwap(val first: Int, val second: Int)
    private data class FloatSignToggle(val index: Int)

    fun apply(
        fftSize: Int,
        work: FloatArray,
        integerSchedule: IntArray
    ) {
        require(fftSize == 1024) {
            "The recovered C1C0 else post-stage is currently ported only for 1024 points."
        }
        require(work.size >= fftSize) {
            "The C1C0 workspace is shorter than 1024 Floats."
        }
        require(integerSchedule.size >= 16) {
            "The 1024-point C1C0 else branch requires schedule entries [8..15]."
        }
        require(work.take(fftSize).all { it.isFinite() }) {
            "The C1C0 workspace contains a non-finite Float."
        }

        var selector = fftSize ushr 2
        var stageScale = 1
        while (selector > 8) {
            stageScale = Math.multiplyExact(stageScale, 2)
            selector = selector ushr 2
        }
        val localRes8 = stageScale
        require(selector == 4 && localRes8 == 8) {
            "The supplied C1C0 schedule does not select the recovered 1024-point else branch."
        }

        val offsets = integerSchedule.copyOfRange(8, 16)
        require(offsets.all { it >= 0 }) {
            "C1C0 schedule offsets must be non-negative."
        }

        val swaps = ArrayList<ComplexSwap>(240)
        val toggles = ArrayList<FloatSignToggle>(32)

        for (outer in 0 until localRes8) {
            for (inner in 0 until outer) {
                val a = Math.addExact(offsets[inner], outer * 4)
                val b = Math.addExact(offsets[outer], inner * 4)

                // Native nested-loop sequence from FUN_18007C1C0's else arm.
                swaps += ComplexSwap(a, b)
                swaps += ComplexSwap(a + 32, b + 32)
                swaps += ComplexSwap(a + 34, b + 544)
                swaps += ComplexSwap(a + 2, b + 512)
                swaps += ComplexSwap(b + 514, a + 514)
                swaps += ComplexSwap(a + 546, b + 546)
                swaps += ComplexSwap(a + 544, b + 34)
                swaps += ComplexSwap(a + 512, b + 96)
            }

            val base = Math.addExact(offsets[outer], outer * 4)
            toggles += FloatSignToggle(base + 1)
            swaps += ComplexSwap(base + 2, base + 512)
            toggles += FloatSignToggle(base + 515)
            toggles += FloatSignToggle(base + 33)
            swaps += ComplexSwap(base + 34, base + 544)
            toggles += FloatSignToggle(base + 547)
        }

        // Validate the entire schedule before the first in-place operation.
        swaps.forEach { swap ->
            require(swap.first >= 0 && swap.second >= 0 &&
                swap.first + 1 < fftSize && swap.second + 1 < fftSize) {
                "C1C0 complex-pair swap ${swap.first}<->${swap.second} exceeds the 1024-Float workspace."
            }
        }
        toggles.forEach { toggle ->
            require(toggle.index in 0 until fftSize) {
                "C1C0 sign-bit toggle at Float ${toggle.index} exceeds the workspace."
            }
        }

        swaps.forEach { swapComplexPairWithImaginarySignToggle(work, swap.first, swap.second) }
        toggles.forEach { toggleSignBit(work, it.index) }

        require(work.take(fftSize).all { it.isFinite() }) {
            "The C1C0 reverse post-stage produced a non-finite Float."
        }
    }

    private fun swapComplexPairWithImaginarySignToggle(
        work: FloatArray,
        first: Int,
        second: Int
    ) {
        val firstReal = work[first]
        val firstImaginary = work[first + 1]
        val secondReal = work[second]
        val secondImaginary = work[second + 1]

        work[first] = secondReal
        work[first + 1] = toggleSignBit(secondImaginary)
        work[second] = firstReal
        work[second + 1] = toggleSignBit(firstImaginary)
    }

    private fun toggleSignBit(work: FloatArray, index: Int) {
        work[index] = toggleSignBit(work[index])
    }

    private fun toggleSignBit(value: Float): Float =
        Float.fromBits(value.toRawBits() xor Int.MIN_VALUE)
}
