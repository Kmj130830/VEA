package com.kmj.vea.engine

/**
 * Circular sample history owned by one FUN_18012B620 phase-transform state.
 *
 * Recovered state fields:
 * - state +0x58: float history buffer;
 * - state +0x70: ring mask;
 * - state +0x78: one 64-bit, monotonically increasing sample cursor.
 *
 * The low 32 bits of the cursor plus the sample index are masked for each
 * physical ring write. The native state does not keep a second independent
 * total-samples counter.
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
    private var sampleCursorSamplesValue: Long = 0L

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

    /** Native state +0x78: logical position to which the next frame is appended. */
    val writeCursorSamples: Long
        @Synchronized get() = sampleCursorSamplesValue

    /** Alias for the same native +0x78 cursor; this is not a separate counter. */
    val totalSamplesWritten: Long
        @Synchronized get() = sampleCursorSamplesValue

    /**
     * Writes a complete raw/overridden phase track in sample order.
     *
     * Native ring index: ((uint32_t)cursor + sampleIndex) & historyMask.
     * The 64-bit cursor advances by the frame length without ring wrapping.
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
        val nextCursor = Math.addExact(sampleCursorSamplesValue, frameSamples)
        val startCursor = sampleCursorSamplesValue

        for (index in phaseTrackRadians.indices) {
            val ringIndex = ((startCursor.toInt().toLong() + index.toLong()) and
                historyMask.toLong()).toInt()
            history[ringIndex] = phaseTrackRadians[index]
        }

        sampleCursorSamplesValue = nextCursor
        return S5MegpoidPhaseTransformHistoryAppend(
            startCursorSamples = startCursor,
            endCursorSamples = nextCursor,
            frameSampleCount = phaseTrackRadians.size,
            totalSamplesWritten = nextCursor
        )
    }

    /** Copies the physical ring storage in native index order [0..mask]. */
    @Synchronized
    fun copyPhysicalRing(): FloatArray = history.copyOf()

    /** Copies the currently retained samples in chronological order. */
    @Synchronized
    fun copyRetainedHistoryOldestToNewest(): FloatArray {
        val retainedCount = minOf(sampleCursorSamplesValue, capacity.toLong()).toInt()
        val oldestAbsoluteSample = sampleCursorSamplesValue - retainedCount.toLong()
        return FloatArray(retainedCount) { index ->
            val absoluteSample = oldestAbsoluteSample + index.toLong()
            val ringIndex = ((absoluteSample.toInt().toLong()) and historyMask.toLong()).toInt()
            history[ringIndex]
        }
    }

    /** Resets the host-side transform-state snapshot to its zero-initialized form. */
    @Synchronized
    fun reset() {
        history.fill(0f)
        sampleCursorSamplesValue = 0L
    }
}

/** Metadata for one native phase-history ring append. */
data class S5MegpoidPhaseTransformHistoryAppend(
    val startCursorSamples: Long,
    val endCursorSamples: Long,
    val frameSampleCount: Int,
    val totalSamplesWritten: Long
)
