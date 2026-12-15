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
    private val totalFrameCount = remainingFrameCount
    private val decrement = 1.0f / remainingFrameCount.toFloat()

    private var currentValue = 1.0f
    private var processedFrameCount = 0

    init {
        require(remainingFrameCount > 0) {
            "The native tail fade requires at least one remaining frame."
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
