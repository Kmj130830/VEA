package com.kmj.vea.engine

/**
 * One complex-pair swap in the positive-direction 1024-point final reorder.
 * Offsets are Float indices into the interleaved complex workspace.
 */
data class S5MegpoidNativeFftComplexPairSwap(
    val firstFloatOffset: Int,
    val secondFloatOffset: Int
)

/**
 * 1024-point positive-direction final reorder from FUN_18007B930.
 *
 * For N=1024 the native base-four reduction selects local_res8=8 and enters
 * the non-uVar5==8 branch. That branch reads the eight schedule offsets at
 * schedule[8..15], emits the ordered complex-pair swaps below, then executes
 * two terminal swaps for each row. Swap construction is stateless; all
 * workspace and schedule ranges are validated before the first write.
 */
object S5MegpoidNativeFftForwardDirectionPostStage1024 :
    S5MegpoidNativeFftForwardPostStage {

    override fun apply(
        fftSize: Int,
        work: FloatArray,
        integerSchedule: IntArray
    ) {
        require(fftSize == 1024) {
            "This FUN_18007B930 port currently covers the native 1024-point branch only."
        }
        require(work.size >= fftSize) {
            "The positive 1024-point post-stage requires 1024 Float work values."
        }
        val swaps = buildSwapPlan(integerSchedule)
        preflightSwaps(swaps, work.size)
        swaps.forEach { swap ->
            val first = swap.firstFloatOffset
            val second = swap.secondFloatOffset
            val real = work[first]
            val imaginary = work[first + 1]
            work[first] = work[second]
            work[first + 1] = work[second + 1]
            work[second] = real
            work[second + 1] = imaginary
        }
    }

    fun buildSwapPlan(integerSchedule: IntArray): List<S5MegpoidNativeFftComplexPairSwap> {
        require(integerSchedule.size >= 16) {
            "FUN_18007B930 needs the eight schedule offsets at integerSchedule[8..15]."
        }

        val localRes8 = 8
        val groupStrideFloats = localRes8 * 4
        val halfSize = 1024 / 2
        val rowOffsets = integerSchedule.copyOfRange(
            localRes8,
            localRes8 * 2
        )
        val swaps = ArrayList<S5MegpoidNativeFftComplexPairSwap>(240)

        fun add(first: Int, second: Int) {
            swaps += S5MegpoidNativeFftComplexPairSwap(first, second)
        }

        for (outer in 0 until localRes8) {
            val outerBase = outer * 4
            val outerSchedule = rowOffsets[outer]

            for (inner in 0 until outer) {
                val innerBase = inner * 4
                val innerSchedule = rowOffsets[inner]

                val firstIndex = outerSchedule + innerBase
                val secondIndex = innerSchedule + outerBase
                var stageIndex = firstIndex + groupStrideFloats

                // First two adjacent radix-four lanes.
                add(firstIndex, secondIndex)
                var secondLane = secondIndex + groupStrideFloats
                add(secondLane, stageIndex)
                stageIndex += halfSize
                add(secondLane + 2, stageIndex)

                // The upper two lanes wrap through the opposite half.
                var firstUpper = stageIndex - groupStrideFloats
                var secondUpper = secondIndex
                val nextSecondBase = secondIndex + 2 + halfSize
                add(firstUpper, secondUpper + 2)
                add(firstUpper + 2, nextSecondBase)

                // Cross the next radix-four pair and its mirrored tail.
                secondLane = nextSecondBase + groupStrideFloats
                val preWrapFirstBase = stageIndex + 2
                val nextFirstBase = preWrapFirstBase - halfSize
                add(secondLane, preWrapFirstBase)
                add(secondLane - 2, nextFirstBase)
                firstUpper = nextFirstBase - groupStrideFloats
                add(firstUpper, nextSecondBase - 2)
            }

            // Two terminal four-Float block rotations for this schedule row.
            val rowBase = outerSchedule + outerBase
            add(rowBase + 2, rowBase + halfSize)
            add(rowBase + 2 + groupStrideFloats,
                rowBase + halfSize + groupStrideFloats)
        }

        return swaps
    }

    private fun preflightSwaps(
        swaps: List<S5MegpoidNativeFftComplexPairSwap>,
        workSize: Int
    ) {
        require(swaps.size == 240) {
            "The native 1024-point post-stage must emit exactly 240 complex-pair swaps."
        }
        swaps.forEachIndexed { index, swap ->
            require(
                swap.firstFloatOffset >= 0 &&
                    swap.secondFloatOffset >= 0 &&
                    swap.firstFloatOffset <= workSize - 2 &&
                    swap.secondFloatOffset <= workSize - 2 &&
                    swap.firstFloatOffset % 2 == 0 &&
                    swap.secondFloatOffset % 2 == 0
            ) {
                "The native 1024-point post-stage swap[$index] is outside the aligned complex workspace."
            }
        }
    }
}
