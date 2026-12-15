package com.kmj.vea.engine

/**
 * Cursor over the already-prepared native Section boundary vector.
 *
 * VSM consumes this vector from its end: it reads end[-1], then decrements
 * the end pointer. The constructor therefore accepts the vector in its
 * post-preparation storage order and makes an owned copy.
 *
 * This class does not generate, sort, or reinterpret the boundary indices.
 */
internal class S5MegpoidSectionBoundaryCursor(
    preparedBoundaryIndices: IntArray
) {
    private val ownedBoundaryIndices = preparedBoundaryIndices.copyOf()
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
