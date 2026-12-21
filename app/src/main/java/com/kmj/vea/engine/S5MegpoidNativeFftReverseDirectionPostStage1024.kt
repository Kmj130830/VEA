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
    private sealed interface Operation {
        data class ComplexSwap(val first: Int, val second: Int) : Operation
        data class FloatSignToggle(val index: Int) : Operation
    }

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

        val operations = ArrayList<Operation>(280)

        for (outer in 0 until localRes8) {
            for (inner in 0 until outer) {
                val a = Math.addExact(offsets[inner], outer * 4)
                val b = Math.addExact(offsets[outer], inner * 4)

                // Native nested-loop sequence from FUN_18007C1C0's else arm.
                operations += Operation.ComplexSwap(a, b)
                operations += Operation.ComplexSwap(a + 32, b + 32)
                operations += Operation.ComplexSwap(a + 34, b + 544)
                operations += Operation.ComplexSwap(a + 2, b + 512)
                operations += Operation.ComplexSwap(b + 514, a + 514)
                // Native: lVar8 = iVar19 + iVar18 (a + 32), lVar7 = iVar14 + 2 (b + 546).
                operations += Operation.ComplexSwap(a + 32, b + 546)
                // Native: lVar8 = iVar14 - 8 (b + 30), lVar7 = iVar19 (a + 514) is handled by the next swap;
                // this pair is (a + 30, b + 34) after the preceding pointer updates.
                operations += Operation.ComplexSwap(a + 30, b + 34)
                // Native lVar8 = iVar14 + localRes8 * -4 resolves to b + 2 here.
                operations += Operation.ComplexSwap(a + 512, b + 2)
            }

            val base = Math.addExact(offsets[outer], outer * 4)
            operations += Operation.FloatSignToggle(base + 1)
            operations += Operation.ComplexSwap(base + 2, base + 512)
            operations += Operation.FloatSignToggle(base + 515)
            operations += Operation.FloatSignToggle(base + 33)
            operations += Operation.ComplexSwap(base + 34, base + 544)
            operations += Operation.FloatSignToggle(base + 547)
        }

        // Validate the complete ordered operation stream before the first
        // in-place write. Preserve native interleaving: outer-loop sign flips
        // occur between the associated complex-pair exchanges.
        operations.forEach { operation ->
            when (operation) {
                is Operation.ComplexSwap -> require(
                    operation.first >= 0 && operation.second >= 0 &&
                        operation.first + 1 < fftSize && operation.second + 1 < fftSize
                ) {
                    "C1C0 complex-pair swap ${operation.first}<->${operation.second} exceeds the 1024-Float workspace."
                }
                is Operation.FloatSignToggle -> require(operation.index in 0 until fftSize) {
                    "C1C0 sign-bit toggle at Float ${operation.index} exceeds the workspace."
                }
            }
        }

        operations.forEach { operation ->
            when (operation) {
                is Operation.ComplexSwap ->
                    swapComplexPairWithImaginarySignToggle(work, operation.first, operation.second)
                is Operation.FloatSignToggle ->
                    toggleSignBit(work, operation.index)
            }
        }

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
