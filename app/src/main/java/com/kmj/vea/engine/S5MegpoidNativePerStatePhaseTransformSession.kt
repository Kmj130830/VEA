package com.kmj.vea.engine

/**
 * Connected host-side execution of one FUN_18012B620 per-state transform.
 *
 * The session composes the recovered stages in native order:
 * raw phase append -> lagged phase-difference track -> direct/recursive
 * interpolation with the state's frame window -> forward real FFT ->
 * one-sided complex-spectrum copy and optional odd-bin sign inversion.
 *
 * The phase-history and interpolation equations are ported from the scalar
 * path. FFT execution uses the portable radix-2 reference kernel
 * S5MegpoidForwardRealFft; it is not claimed to be bit-identical to the
 * vendor's embedded FUN_180040630 executor or its plan/workspace lifecycle.
 *
 * [selector] remains a required per-call input because its upstream render
 * state binding is not inferred from the phase-state constructor's cyclic
 * interpolation index.
 */
class S5MegpoidNativePerStatePhaseTransformSession(
    val configuration: S5MegpoidNativePhaseTransformStateConfiguration,
    private val forwardFft: S5MegpoidForwardRealFftKernel =
        S5MegpoidForwardRealFft(configuration.fftSize)
) {
    private val history = configuration.createHistoryBuffer()

    init {
        require(forwardFft.fftSize == configuration.fftSize) {
            "The reference FFT size must match the configured native phase state."
        }
    }

    /** Completed phase-transform frames since the last reset. */
    val processedFrameCount: Long
        @Synchronized get() = history.writeCursorSamples /
            configuration.frameSampleCount.toLong()

    /** Native state +0x78 equivalent: cumulative phase samples appended. */
    val writeCursorSamples: Long
        @Synchronized get() = history.writeCursorSamples

    /**
     * Validates the next native history-window coordinates without mutating
     * the phase ring. Composite sessions call this before advancing pitch,
     * excitation or raw-phase state.
     */
    @Synchronized
    internal fun validateNextFrame(selector: Int) {
        preflightHistoryWindow(selector)
    }

    /**
     * Preflights a whole pitch window against future phase-history cursors.
     * This lets the composite VSM window path reject a bad later selector
     * before any earlier pitch/excitation frame mutates state.
     */
    @Synchronized
    internal fun validateNextFrames(selectors: IntArray) {
        var cursorBeforeAppend = history.writeCursorSamples
        val frameSamples = configuration.frameSampleCount.toLong()
        selectors.forEach { selector ->
            preflightHistoryWindow(selector, cursorBeforeAppend)
            cursorBeforeAppend = Math.addExact(cursorBeforeAppend, frameSamples)
        }
    }

    /**
     * Executes one per-state phase transform.
     *
     * All caller-owned controls remain explicit: current F0 is the scalar
     * forwarded to the interpolation kernel, and selector is the native
     * history-window selector argument. The method does not substitute
     * delayed raw theta for the later transformed phase output.
     */
    @Synchronized
    fun processFrame(
        rawPhaseTrackRadians: FloatArray,
        currentFrequencyHz: Float,
        selector: Int
    ): S5MegpoidNativePerStatePhaseTransformResult {
        require(rawPhaseTrackRadians.size == configuration.frameSampleCount) {
            "Raw phase track must contain exactly ${configuration.frameSampleCount} samples."
        }
        require(rawPhaseTrackRadians.all { it.isFinite() }) {
            "Raw phase track contains a non-finite sample."
        }
        require(currentFrequencyHz.isFinite()) {
            "Per-state phase-transform frequency must be finite."
        }

        // Catch arithmetic overflow in the exact post-append history window
        // before mutating the state-owned ring.
        preflightHistoryWindow(selector)

        val append = history.appendFrame(rawPhaseTrackRadians)
        val differenceTrack = history.buildNativePhaseDifferenceTrack(
            frameSampleCount = configuration.frameSampleCount,
            outputTrackLength = configuration.windowGeometry,
            selector = selector,
            lagFrameControl = configuration.phaseHistoryLagBlocks,
            lagSampleOffset = configuration.phaseHistoryLeftPadding,
            referenceSampleOffset = configuration.fftHalfSize
        )
        val interpolated = configuration.interpolatePhaseDifferences(
            phaseDifferencesRadians = differenceTrack.phaseDifferencesRadians,
            currentFrequencyHz = currentFrequencyHz
        )

        // The vendor executor is not yet ported. Keep the reference transform
        // behind this seam so a later native-plan-compatible executor can be
        // substituted without changing history/interpolation semantics.
        val fftScratch = forwardFft.transform(interpolated.copyWeightedOutput())
        val spectrum = S5MegpoidNativeSpectrumHandoff.copyOneSidedSpectrum(
            fftScratchInterleaved = fftScratch,
            fftSize = configuration.fftSize,
            invertOddBinSigns = configuration.invertOddComplexBins
        )

        return S5MegpoidNativePerStatePhaseTransformResult(
            historyAppend = append,
            currentFrequencyHz = currentFrequencyHz,
            referencePhaseRadians = differenceTrack.referencePhaseRadians,
            referenceWasAvailable = differenceTrack.referenceWasAvailable,
            validPhaseSampleCount = differenceTrack.validPhaseSampleCount,
            phaseDifferencesRadians = differenceTrack.phaseDifferencesRadians,
            interpolatedFrame = interpolated,
            fftSize = spectrum.fftSize,
            complexBinCount = spectrum.complexBinCount,
            oddBinSignsInverted = spectrum.oddBinSignsInverted,
            spectrumValues = spectrum.interleavedComplexValues
        )
    }

    /** Resets the state-owned raw phase ring and its logical cursor. */
    @Synchronized
    fun reset() {
        history.reset()
    }

    private fun preflightHistoryWindow(selector: Int) =
        preflightHistoryWindow(selector, history.writeCursorSamples)

    private fun preflightHistoryWindow(
        selector: Int,
        cursorBeforeAppend: Long
    ) {
        val frameSamples = configuration.frameSampleCount.toLong()
        val cursorAfterFrame = Math.addExact(
            cursorBeforeAppend,
            frameSamples
        )
        val frameOrdinal = cursorAfterFrame / frameSamples
        val selectorAndLag = Math.subtractExact(
            Math.addExact(selector.toLong(), -1L),
            configuration.phaseHistoryLagBlocks.toLong()
        )
        val selectedFrameOrdinal = Math.addExact(selectorAndLag, frameOrdinal)
        val frameAlignedStart = Math.multiplyExact(
            selectedFrameOrdinal,
            frameSamples
        )
        val historyStart = Math.subtractExact(
            frameAlignedStart,
            configuration.phaseHistoryLeftPadding.toLong()
        )
        val referenceCandidate = Math.addExact(
            historyStart,
            configuration.fftHalfSize.toLong()
        )
        // The per-sample address loop also uses checked addition.
        Math.addExact(historyStart, configuration.windowGeometry.toLong() - 1L)
        // Keep the reference calculation explicit even when it is outside
        // [0, cursorAfterFrame); the native path substitutes a zero reference.
        referenceCandidate
    }
}

/** Immutable snapshot of one connected per-state phase-transform invocation. */
class S5MegpoidNativePerStatePhaseTransformResult(
    val historyAppend: S5MegpoidPhaseTransformHistoryAppend,
    val currentFrequencyHz: Float,
    val referencePhaseRadians: Float,
    val referenceWasAvailable: Boolean,
    val validPhaseSampleCount: Int,
    phaseDifferencesRadians: FloatArray,
    val interpolatedFrame: S5MegpoidNativePhaseTransformInterpolatedFrame,
    val fftSize: Int,
    val complexBinCount: Int,
    val oddBinSignsInverted: Boolean,
    spectrumValues: FloatArray
) {
    private val differences = phaseDifferencesRadians.copyOf()
    private val spectrum = spectrumValues.copyOf()

    init {
        require(currentFrequencyHz.isFinite())
        require(referencePhaseRadians.isFinite())
        require(validPhaseSampleCount in 0..differences.size)
        require(differences.isNotEmpty() && differences.all { it.isFinite() })
        require(fftSize >= 2 && (fftSize and (fftSize - 1)) == 0)
        require(complexBinCount == fftSize / 2 + 1)
        require(spectrum.size.toLong() == complexBinCount.toLong() * 2L)
        require(spectrum.all { it.isFinite() })
    }

    val phaseDifferenceSampleCount: Int
        get() = differences.size

    val spectrumFloatCount: Int
        get() = spectrum.size

    fun copyPhaseDifferencesRadians(): FloatArray = differences.copyOf()

    /** [real0, imag0, real1, imag1, ...], after native odd-bin sign handling. */
    fun copyInterleavedSpectrum(): FloatArray = spectrum.copyOf()
}
