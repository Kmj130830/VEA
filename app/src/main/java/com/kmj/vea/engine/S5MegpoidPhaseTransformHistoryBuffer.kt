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

    /**
     * Resolves the scalar FUN_18012B620 history window after the current frame
     * has already been appended.
     *
     * Native formula:
     *   base = ((selector - 1 + (cursor / frameSamples - lagFrameControl))
     *           * frameSamples) - lagSampleOffset
     *   reference = base + referenceSampleOffset
     *
     * The reference is available only when it is in [0, cursor). The native
     * routine substitutes 0.0 for an unavailable reference sample.
     */
    @Synchronized
    fun resolveNativeLagWindow(
        frameSampleCount: Int,
        outputTrackLength: Int,
        selector: Int,
        lagFrameControl: Int,
        lagSampleOffset: Int,
        referenceSampleOffset: Int
    ): S5MegpoidPhaseHistoryWindow {
        require(frameSampleCount > 0) {
            "Native phase-history frame sample count must be positive."
        }
        require(outputTrackLength >= 0) {
            "Native phase-history output length cannot be negative."
        }

        val cursor = sampleCursorSamplesValue
        val frameOrdinal = cursor / frameSampleCount.toLong()
        val selectorAndLag = Math.subtractExact(
            Math.addExact(selector.toLong(), -1L),
            lagFrameControl.toLong()
        )
        val selectedFrameOrdinal = Math.addExact(selectorAndLag, frameOrdinal)
        val frameAlignedStart = Math.multiplyExact(
            selectedFrameOrdinal,
            frameSampleCount.toLong()
        )
        val historyStart = Math.subtractExact(frameAlignedStart, lagSampleOffset.toLong())
        val referenceCandidate = Math.addExact(historyStart, referenceSampleOffset.toLong())
        val validReference = referenceCandidate.takeIf { it >= 0L && it < cursor }

        return S5MegpoidPhaseHistoryWindow(
            historyStartSample = historyStart,
            referenceSampleCandidate = referenceCandidate,
            referenceSampleIndex = validReference,
            cursorAfterFrameSamples = cursor,
            outputTrackLength = outputTrackLength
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

/** Scalar native phase-history window address calculation (before phase differencing). */
data class S5MegpoidPhaseHistoryWindow(
    val historyStartSample: Long,
    val referenceSampleCandidate: Long,
    val referenceSampleIndex: Long?,
    val cursorAfterFrameSamples: Long,
    val outputTrackLength: Int
)
