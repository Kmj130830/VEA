package com.kmj.vea.engine

/**
 * Stateful producer for the S5API phase track used to obtain the raw
 * per-frame theta centre in FUN_1800C7AD0.
 *
 * Native state:
 * - root word +0x7DE: previous frame's ending phase in radians;
 * - root word +0x7DF: previous frame's F0 in Hz;
 * - root +0x7E0: per-sample phase track;
 * - root word +0x03: samples generated for this frame;
 * - root word +0x04: sample rate.
 *
 * The S5API consumer selects phaseTrack[frameSamples / 2]. A later native
 * history/override stage can replace that raw centre before multipart
 * modulation; that delayed selection is deliberately not implemented here.
 */
class S5MegpoidPhaseTrackAccumulator(
    val frameSamples: Int,
    val sampleRateHz: Int,
    initialPhaseRadians: Float = 0f,
    initialPreviousFrequencyHz: Float = 0f
) {
    private var phaseRadians = normalizePhase(initialPhaseRadians)
    private var previousFrequencyHz = initialPreviousFrequencyHz

    init {
        require(frameSamples > 0) { "Native phase frame length must be positive." }
        require(sampleRateHz > 0) { "Native phase sample rate must be positive." }
        require(initialPhaseRadians.isFinite()) { "Initial phase must be finite." }
        require(initialPreviousFrequencyHz.isFinite() && initialPreviousFrequencyHz >= 0f) {
            "Previous F0 must be finite and non-negative."
        }
    }

    /**
     * Generates one frame using the native float32 operation order.
     *
     * When phase tracking is disabled, native sets the local theta centre to
     * zero and leaves the phase/F0 history untouched.
     */
    @Synchronized
    fun processFrame(
        currentFrequencyHz: Float,
        phaseTrackingEnabled: Boolean = true
    ): S5MegpoidRawThetaCenterFrame {
        require(currentFrequencyHz.isFinite() && currentFrequencyHz >= 0f) {
            "Current F0 must be finite and non-negative."
        }

        if (!phaseTrackingEnabled) {
            return S5MegpoidRawThetaCenterFrame(
                phaseTrackRadians = FloatArray(frameSamples),
                rawThetaCenterRadians = 0f,
                endingPhaseRadians = phaseRadians,
                previousFrequencyHz = previousFrequencyHz,
                phaseTrackingEnabled = false
            )
        }

        val deltaFrequency = (currentFrequencyHz - previousFrequencyHz) /
            frameSamples.toFloat()
        var phase = phaseRadians
        val track = FloatArray(frameSamples)
        for (sampleIndex in 0 until frameSamples) {
            val interpolatedFrequency = sampleIndex.toFloat() * deltaFrequency +
                previousFrequencyHz
            val phaseAdvance = (interpolatedFrequency * TWO_PI) / sampleRateHz.toFloat()
            phase = normalizePhase(phase + phaseAdvance)
            track[sampleIndex] = phase
        }

        phaseRadians = track[frameSamples - 1]
        previousFrequencyHz = currentFrequencyHz
        return S5MegpoidRawThetaCenterFrame(
            phaseTrackRadians = track,
            rawThetaCenterRadians = track[frameSamples / 2],
            endingPhaseRadians = phaseRadians,
            previousFrequencyHz = previousFrequencyHz,
            phaseTrackingEnabled = true
        )
    }

    /** Starts a new native render state; pass the selected RNG phase when enabled. */
    @Synchronized
    fun reset(
        initialPhaseRadians: Float = 0f,
        initialPreviousFrequencyHz: Float = 0f
    ) {
        require(initialPhaseRadians.isFinite()) { "Initial phase must be finite." }
        require(initialPreviousFrequencyHz.isFinite() && initialPreviousFrequencyHz >= 0f) {
            "Previous F0 must be finite and non-negative."
        }
        phaseRadians = normalizePhase(initialPhaseRadians)
        previousFrequencyHz = initialPreviousFrequencyHz
    }

    @Synchronized
    fun snapshotState(): S5MegpoidPhaseTrackState =
        S5MegpoidPhaseTrackState(phaseRadians, previousFrequencyHz)

    private fun normalizePhase(value: Float): Float {
        val wrapped = value % TWO_PI
        return if (wrapped < 0f) wrapped + TWO_PI else wrapped
    }

    companion object {
        /** Native single-precision literal 6.2831855f. */
        const val TWO_PI: Float = 6.2831855f
    }
}

/** Immutable state snapshot after a phase-track frame. */
data class S5MegpoidPhaseTrackState(
    val endingPhaseRadians: Float,
    val previousFrequencyHz: Float
)

/**
 * Result before the separate native history/override selection.
 * [rawThetaCenterRadians] is phaseTrack[frameSamples / 2], not a delayed
 * final multipart theta value.
 */
class S5MegpoidRawThetaCenterFrame internal constructor(
    phaseTrackRadians: FloatArray,
    val rawThetaCenterRadians: Float,
    val endingPhaseRadians: Float,
    val previousFrequencyHz: Float,
    val phaseTrackingEnabled: Boolean
) {
    private val phaseTrack = phaseTrackRadians.copyOf()

    val frameSamples: Int
        get() = phaseTrack.size

    fun copyPhaseTrackRadians(): FloatArray = phaseTrack.copyOf()
}
