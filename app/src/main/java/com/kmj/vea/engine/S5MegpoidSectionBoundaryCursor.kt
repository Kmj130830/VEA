package com.kmj.vea.engine

/**
 * Cursor over the already-prepared native Section boundary vector.
 *
 * VSM first reverses the collected 32-bit boundary vector in place through
 * FUN_1802bdb20, then consumes it from its end (end[-1], followed by an end
 * decrement). Together those operations consume the original append order.
 *
 * The constructor copies the original append order and performs the same
 * reversal once. It does not generate or reinterpret boundary indices.
 */
internal class S5MegpoidSectionBoundaryCursor(
    appendedBoundaryIndices: IntArray
) {
    private val ownedBoundaryIndices = appendedBoundaryIndices.copyOf().apply {
        reverse()
    }
    private var endExclusive = ownedBoundaryIndices.size

    val pendingBoundaryCount: Int
        get() = endExclusive

    /**
     * Pops the final pending native boundary, or returns null when empty.
     *
     * [isFinalPendingBoundary] is true exactly when this pop makes the
     * prepared vector empty, matching the native begin == end comparison.
     */
    fun popLast(): Selection? {
        if (endExclusive == 0) return null

        endExclusive -= 1
        return Selection(
            boundaryIndex = ownedBoundaryIndices[endExclusive],
            pendingBoundaryCount = endExclusive
        )
    }

    data class Selection(
        val boundaryIndex: Int,
        val pendingBoundaryCount: Int
    ) {
        val isFinalPendingBoundary: Boolean
            get() = pendingBoundaryCount == 0

        /**
         * Creates the native tail-fade state only for the final prepared
         * Section. [sectionStartFrame] is the current pitch-track frame at
         * which this selected Section becomes active.
         */
        fun createTailFadeIfFinal(
            pitchFrameCount: Int,
            sectionStartFrame: Int
        ): S5MegpoidSectionFadeAccumulator? =
            if (isFinalPendingBoundary) {
                S5MegpoidSectionFadeAccumulator.forFinalSection(
                    pitchFrameCount = pitchFrameCount,
                    finalSectionStartFrame = sectionStartFrame
                )
            } else {
                null
            }
    }
}
