package com.kmj.vea.engine

/**
 * Stateful port of the final-Section fade accumulator in FUN_1801454A0.
 *
 * The native loop applies the current value squared to the edge envelope,
 * then subtracts 1 / remainingFrameCount using float32 arithmetic. This
 * class preserves that repeated-subtraction recurrence.
 *
 * Construct it only when the native boundary scheduler has selected the
 * final Section and activated the tail-fade branch.
 */
internal class S5MegpoidSectionFadeAccumulator(
    remainingFrameCount: Int
) {
    private val totalFrameCount = remainingFrameCount.also {
        require(it > 0) {
            "The native tail fade requires at least one remaining frame."
        }
    }
    private val decrement = 1.0f / totalFrameCount.toFloat()

    private var currentValue = 1.0f
    private var processedFrameCount = 0

    companion object {
        /**
         * Creates the fade state at the beginning of the final Section tail.
         *
         * Native sets fadeStep to 1 / (pitchFrameCount - currentFrameIndex)
         * when the prepared Section-boundary list is exhausted.
         */
        fun forFinalSection(
            pitchFrameCount: Int,
            finalSectionStartFrame: Int
        ): S5MegpoidSectionFadeAccumulator {
            require(pitchFrameCount > 0) {
                "The native pitch frame count must be positive."
            }
            require(finalSectionStartFrame in 0 until pitchFrameCount) {
                "The final Section start must belong to the pitch frame range."
            }
            return S5MegpoidSectionFadeAccumulator(
                remainingFrameCount = pitchFrameCount - finalSectionStartFrame
            )
        }
    }

    val remainingFrames: Int
        get() = totalFrameCount - processedFrameCount

    /**
     * Multiplies [edgeEnvelope] by the current fade value squared, then
     * advances the state exactly once using the native float32 subtraction.
     *
     * The final call uses the last pre-decrement value; the state reaches
     * zero only after that frame has been applied.
     */
    fun applyToEdgeEnvelope(edgeEnvelope: Float): Float {
        check(processedFrameCount < totalFrameCount) {
            "The native tail fade has already consumed every remaining frame."
        }

        val fadeSquare = currentValue * currentValue
        val fadedEnvelope = fadeSquare * edgeEnvelope
        currentValue = currentValue - decrement
        processedFrameCount += 1
        return fadedEnvelope
    }
}
