package com.kmj.vea.engine

/**
 * Circular sample history owned by one FUN_18012B620 phase-transform state.
 *
 * Recovered state fields:
 * - state +0x58: float history buffer;
 * - state +0x68: power-of-two ring mask;
 * - state +0x70: logical sample write cursor;
 * - state +0x78: total phase samples written.
 *
 * This class ports only the sample-recording stage. Lag selection, phase
 * differencing, recursive interpolation, FFT execution and odd-bin inversion
 * remain in the separate native per-state transform and are not approximated.
 */
class S5MegpoidPhaseTransformHistoryBuffer(
    val historyMask: Int
) {
    val capacity: Int
    private val history: FloatArray
    private var writeCursorSamplesValue: Long = 0L
    private var totalSamplesWrittenValue: Long = 0L

    init {
        require(historyMask >= 0 && historyMask != Int.MAX_VALUE) {
            "Native phase-history mask must be a non-negative power-of-two mask."
        }
        val size = historyMask + 1
        require(size > 0 && (size and (size - 1)) == 0) {
            "Native phase-history mask must be capacity - 1 for a power-of-two ring."
        }
        capacity = size
        history = FloatArray(capacity)
    }

    /** Logical sample position to which the next frame will be appended. */
    @Synchronized
    val writeCursorSamples: Long
        get() = writeCursorSamplesValue

    /** Total phase samples appended since the current transform state was reset. */
    @Synchronized
    val totalSamplesWritten: Long
        get() = totalSamplesWrittenValue

    /**
     * Writes a complete raw/overridden phase track in sample order.
     *
     * The native index is masked per sample; the logical cursor and total
     * sample count are tracked separately so wraparound never loses history
     * length information.
     */
    @Synchronized
    fun appendFrame(phaseTrackRadians: FloatArray): S5MegpoidPhaseTransformHistoryAppend {
        require(phaseTrackRadians.isNotEmpty()) {
            "Native phase-history append requires at least one sample."
        }
        require(phaseTrackRadians.all { it.isFinite() }) {
            "Native phase-history input contains a non-finite phase sample."
        }

        val frameSamples = phaseTrackRadians.size.toLong()
        val nextCursor = Math.addExact(writeCursorSamplesValue, frameSamples)
        val nextTotal = Math.addExact(totalSamplesWrittenValue, frameSamples)
        val startCursor = writeCursorSamplesValue

        for (index in phaseTrackRadians.indices) {
            val absoluteSample = startCursor + index.toLong()
            val ringIndex = (absoluteSample and historyMask.toLong()).toInt()
            history[ringIndex] = phaseTrackRadians[index]
        }

        writeCursorSamplesValue = nextCursor
        totalSamplesWrittenValue = nextTotal
        return S5MegpoidPhaseTransformHistoryAppend(
            startCursorSamples = startCursor,
            endCursorSamples = nextCursor,
            frameSampleCount = phaseTrackRadians.size,
            totalSamplesWritten = nextTotal
        )
    }

    /** Copies the physical ring storage in native index order [0..mask]. */
    @Synchronized
    fun copyPhysicalRing(): FloatArray = history.copyOf()

    /** Copies the currently retained samples in chronological order. */
    @Synchronized
    fun copyRetainedHistoryOldestToNewest(): FloatArray {
        val retainedCount = minOf(totalSamplesWrittenValue, capacity.toLong()).toInt()
        val oldestAbsoluteSample = writeCursorSamplesValue - retainedCount.toLong()
        return FloatArray(retainedCount) { index ->
            val absoluteSample = oldestAbsoluteSample + index.toLong()
            history[(absoluteSample and historyMask.toLong()).toInt()]
        }
    }

    /** Resets the host-side transform-state snapshot to its zero-initialized form. */
    @Synchronized
    fun reset() {
        history.fill(0f)
        writeCursorSamplesValue = 0L
        totalSamplesWrittenValue = 0L
    }
}

/** Metadata for one native phase-history ring append. */
data class S5MegpoidPhaseTransformHistoryAppend(
    val startCursorSamples: Long,
    val endCursorSamples: Long,
    val frameSampleCount: Int,
    val totalSamplesWritten: Long
)
