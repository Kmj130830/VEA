package com.kmj.vea.engine

/**
 * Stateful bridge from periodic/noise excitation chunks to one-sided complex
 * spectra. Generic mode reads the latest FFT-sized history window; native
 * alignment mode reproduces the independent sample-write and delayed frame-
 * read cursors used by S5API FUN_18012B150.
 *
 * For native mode, the constructor derives a power-of-two circular history
 * capacity from fftSize and hopSamples. Its frameReadCursor starts at
 * -(ceil(fftSize / hopSamples) * hopSamples + fftSize / 2), as initialized by
 * FUN_180128C40. Native history begins zero-filled.
 *
 * initialHistory is chronological [oldest..newest]. In generic mode it
 * seeds the history immediately before the first write. Native mode rejects
 * non-zero initial history because the observed native constructor zeroes
 * its ring before frame processing.
 */
/**
 * The native per-frame phase, waveform, and transform outputs.
 *
 * [phaseTrajectorySamples] is the exact 320-sample phase payload copied to
 * render-root +0xA0. [providerExcitationSamples] is the generated excitation
 * hop copied to +0xB8. [interleavedSpectrum] is the one-sided complex
 * excitation FFT when the native gate allows it; null means the hop and
 * phase trajectory were generated but the FFT stage was skipped. None of
 * these values is the final neural model spectrum or rendered PCM.
 */
data class S5MegpoidNativeExcitationFrameOutput(
    val phaseTrajectorySamples: FloatArray,
    val providerExcitationSamples: FloatArray,
    val interleavedSpectrum: FloatArray?
) {
    val excitationFftSkipped: Boolean
        get() = interleavedSpectrum == null
}

class S5MegpoidForwardExcitationSession internal constructor(
    private val excitationGenerator: S5MegpoidExcitationGenerator,
    val fftSize: Int,
    val hopSamples: Int,
    frameWindow: FloatArray,
    initialHistory: FloatArray = FloatArray(fftSize),
    private val nativeHistoryAlignment: Boolean = false,
    private val framePitchBounds: S5MegpoidFramePitchBounds = S5MegpoidFramePitchBounds.DEFAULT,
    private val nativeFftGateState: S5MegpoidNativeFftGateState? = null
) {
    private val fft = S5MegpoidForwardRealFft(fftSize)
    private val window = frameWindow.copyOf()
    private val historyCapacity = if (nativeHistoryAlignment) {
        nativeHistoryCapacity(fftSize, hopSamples)
    } else {
        fftSize
    }
    private val historyMask = historyCapacity - 1
    private val history = FloatArray(historyCapacity)
    private var writeCursor = 0L
    private var nativeReadCursor = if (nativeHistoryAlignment) {
        nativeInitialReadCursor(fftSize, hopSamples)
    } else {
        0L
    }
    private var processedFrameCountValue = 0L
    private var lastPhaseTrajectorySamples = FloatArray(hopSamples)
    private var lastExcitationSamples = FloatArray(hopSamples)

    internal val historyCapacityForTesting: Int
        get() = historyCapacity

    internal val writeCursorForTesting: Long
        @Synchronized get() = writeCursor

    internal val readCursorForTesting: Long
        @Synchronized get() = if (nativeHistoryAlignment) nativeReadCursor else writeCursor

    init {
        require(hopSamples in 1..fftSize) {
            "Excitation hop must be between one sample and the FFT size."
        }
        require(window.size == fftSize) {
            "Excitation frame window must contain exactly $fftSize coefficients."
        }
        require(initialHistory.size == fftSize) {
            "Initial excitation history must contain exactly $fftSize samples."
        }
        require(nativeFftGateState == null || nativeHistoryAlignment) {
            "The native FFT gate requires native excitation history alignment."
        }
        require(window.all { it.isFinite() } && initialHistory.all { it.isFinite() }) {
            "Excitation window or initial history contains a non-finite value."
        }
        if (nativeHistoryAlignment) {
            require(initialHistory.all { it == 0f }) {
                "The native excitation ring starts zero-filled; non-zero initial history is unsupported."
            }
        } else {
            initialHistory.copyInto(history)
        }
    }

    val processedFrameCount: Long
        @Synchronized get() = processedFrameCountValue

    /**
     * Runs one frame with the default excitation gains supplied by the native
     * AI Megpoid render path: root +0x614 (0.01) and callsite constant 0.1.
     * F0 remains a per-frame renderer input.
     */
    @Synchronized
    fun processNativeFrame(targetF0: Float): FloatArray {
        check(nativeHistoryAlignment) {
            "Native excitation defaults require native history alignment."
        }
        check(nativeFftGateState?.skipsExcitationFft != true) {
            "The native gate skips the excitation FFT for this frame. " +
                "Use processNativeProviderFrame() to retrieve the generated +0xB8 samples."
        }
        return processFrameInternal(
            targetF0 = targetF0,
            targetNoiseGain = NATIVE_DEFAULT_NOISE_GAIN,
            targetHarmonicGain = NATIVE_DEFAULT_HARMONIC_GAIN,
            computeSpectrum = true
        )!!
    }

    /**
     * Processes one native excitation frame. The provider sample hop is always
     * returned; its FFT spectrum is null when the recovered native gate skips
     * the window/FFT stage.
     */
    @Synchronized
    fun processNativeProviderFrame(targetF0: Float): S5MegpoidNativeExcitationFrameOutput {
        check(nativeHistoryAlignment) {
            "Native provider output requires native history alignment."
        }
        val spectrum = processFrameInternal(
            targetF0 = targetF0,
            targetNoiseGain = NATIVE_DEFAULT_NOISE_GAIN,
            targetHarmonicGain = NATIVE_DEFAULT_HARMONIC_GAIN,
            computeSpectrum = nativeFftGateState?.skipsExcitationFft != true
        )
        return S5MegpoidNativeExcitationFrameOutput(
            phaseTrajectorySamples = copyLastPhaseTrajectorySamples(),
            providerExcitationSamples = copyLastExcitationSamples(),
            interleavedSpectrum = spectrum
        )
    }

    /**
     * Uses the default native 150..880 Hz fallback bounds when no optional
     * pitch_range model property overrides them.
     */
    fun processNativeProviderFrameFromPitchCents(
        pitchCents: Float
    ): S5MegpoidNativeExcitationFrameOutput {
        val targetF0 = S5MegpoidFramePitchConverter.fromPitchCents(
            pitchCents = pitchCents,
            bounds = framePitchBounds
        )
        return processNativeProviderFrame(targetF0)
    }

    /**
     * Converts VSM's frame pitch-cents value, then returns the provider sample
     * payload and excitation spectrum as one frame result.
     */
    fun processNativeProviderFrameFromPitchCents(
        pitchCents: Float,
        minimumFrequencyHz: Float,
        maximumFrequencyHz: Float
    ): S5MegpoidNativeExcitationFrameOutput {
        val targetF0 = S5MegpoidFramePitchConverter.fromPitchCents(
            pitchCents = pitchCents,
            minimumFrequencyHz = minimumFrequencyHz,
            maximumFrequencyHz = maximumFrequencyHz
        )
        return processNativeProviderFrame(targetF0)
    }

    /**
     * Processes a complete VSM-composed note-pitch window through the
     * stateful native excitation session in frame order.
     *
     * Each +0x08-equivalent cents value first receives the VSM region
     * callback clamp ([-6900, 6200], with NaN mapped to -6900), then is
     * converted with the voicebank's active pitch_range bounds. One excitation
     * hop is generated and the native history/read cursors advance.
     * The returned spectra are excitation-only; they are not the neural
     * model's final spectrum or PCM. The DirectPitches missing sentinel is
     * therefore clamped to -6900 cents before the native below-40-Hz bypass.
     */
    @Synchronized
    internal fun processNativeProviderFramesFromComposedPitch(
        pitchWindow: VsmComposedNotePitchFrameSnapshot
    ): List<S5MegpoidNativeExcitationFrameOutput> {
        check(nativeHistoryAlignment) {
            "Composed note-pitch windows require native excitation history alignment."
        }
        return List(pitchWindow.frameCount) { frameIndex ->
            val callbackPitchCents = S5MegpoidRegionFrameStateBuilder.clampPitchCents(
                pitchWindow.frameAt(frameIndex).composedPitchCents
            )
            processNativeProviderFrameFromPitchCents(callbackPitchCents)
        }
    }

    /** Uses native fallback bounds (150..880 Hz) when pitch_range is absent. */
    fun processNativeFrameFromPitchCents(pitchCents: Float): FloatArray {
        val targetF0 = S5MegpoidFramePitchConverter.fromPitchCents(
            pitchCents = pitchCents,
            bounds = framePitchBounds
        )
        return processNativeFrame(targetF0)
    }

    /**
     * Accepts the pitch-cents value read from VSM frameState +0x08, converts
     * it using the native A4 reference and explicit renderer F0 bounds, then
     * runs one frame with the normal AI Megpoid excitation gains.
     */
    fun processNativeFrameFromPitchCents(
        pitchCents: Float,
        minimumFrequencyHz: Float,
        maximumFrequencyHz: Float
    ): FloatArray {
        val targetF0 = S5MegpoidFramePitchConverter.fromPitchCents(
            pitchCents = pitchCents,
            minimumFrequencyHz = minimumFrequencyHz,
            maximumFrequencyHz = maximumFrequencyHz
        )
        return processNativeFrame(targetF0)
    }

    /**
     * Generates one hop, appends it to the circular history and transforms
     * the selected FFT window. Native mode reads at its independent delayed
     * frameReadCursor; generic mode reads the latest fftSize samples.
     *
     * The returned spectrum is excitation-only, not the neural model's final
     * complex spectrum or its active neural output.
     */
    @Synchronized
    fun processFrame(
        targetF0: Float,
        targetNoiseGain: Float,
        targetHarmonicGain: Float
    ): FloatArray = processFrameInternal(
        targetF0 = targetF0,
        targetNoiseGain = targetNoiseGain,
        targetHarmonicGain = targetHarmonicGain,
        computeSpectrum = true
    )!!

    /**
     * Shared frame implementation. The no-FFT branch mirrors
     * FUN_18012B150: it still generates/caches the hop and advances the native
     * sample/read cursors, but returns before windowing and FFT.
     */
    private fun processFrameInternal(
        targetF0: Float,
        targetNoiseGain: Float,
        targetHarmonicGain: Float,
        computeSpectrum: Boolean
    ): FloatArray? {
        require(targetF0.isFinite() && targetF0 >= 0f) {
            "Target F0 must be a finite non-negative value."
        }
        require(targetNoiseGain.isFinite() && targetHarmonicGain.isFinite()) {
            "Excitation gains must be finite."
        }
        check(processedFrameCountValue < Long.MAX_VALUE) {
            "Excitation frame counter overflowed."
        }
        check(writeCursor <= Long.MAX_VALUE - hopSamples.toLong())
        if (nativeHistoryAlignment) {
            check(nativeReadCursor <= Long.MAX_VALUE - hopSamples.toLong())
        }

        val generated = excitationGenerator.generateFrame(
            sampleCount = hopSamples,
            targetF0 = targetF0,
            targetNoiseGain = targetNoiseGain,
            targetHarmonicGain = targetHarmonicGain
        )
        lastPhaseTrajectorySamples = generated.phaseTrajectorySamples
        val chunk = generated.excitationSamples
        // Native FUN_18012B470 copies the phase trajectory into +0xA0.
        // Native FUN_18012B450 copies this exact excitation hop into +0xB8.
        lastExcitationSamples = chunk
        for (sample in chunk) {
            history[writeCursor.toInt() and historyMask] = sample
            writeCursor++
        }

        // Both branches advance the native read cursor after generating a hop.
        // The skip branch returns before windowing and forward FFT.
        if (nativeHistoryAlignment) nativeReadCursor += hopSamples.toLong()
        processedFrameCountValue++
        if (!computeSpectrum) return null

        val frameStart = if (nativeHistoryAlignment) {
            nativeReadCursor - hopSamples.toLong()
        } else {
            writeCursor - fftSize.toLong()
        }
        val windowedFrame = FloatArray(fftSize) { index ->
            history[(frameStart + index.toLong()).toInt() and historyMask] * window[index]
        }
        require(windowedFrame.all { it.isFinite() }) {
            "Windowed excitation frame contains a non-finite sample."
        }
        return fft.transform(windowedFrame)
    }

    /**
     * Returns the last generated cumulative phase trajectory, matching the
     * count*4 payload copied by FUN_18012B470 into the provider's +0xA0 vector.
     */
    @Synchronized
    fun copyLastPhaseTrajectorySamples(): FloatArray =
        lastPhaseTrajectorySamples.copyOf()

    /**
     * Returns the last generated excitation hop, matching the count*4 payload
     * copied by FUN_18012B450 into the provider's +0xB8 vector.
     */
    @Synchronized
    fun copyLastExcitationSamples(): FloatArray = lastExcitationSamples.copyOf()

    /** Returns the latest fftSize samples in chronological order. */
    @Synchronized
    fun copyHistoryOldestToNewest(): FloatArray {
        val start = writeCursor - fftSize.toLong()
        return FloatArray(fftSize) { index ->
            history[(start + index.toLong()).toInt() and historyMask]
        }
    }

    /** Resets excitation dynamics, history storage, and the native read cursor. */
    @Synchronized
    fun reset(
        initialPhase: Float = 0f,
        initialHistory: FloatArray = FloatArray(fftSize)
    ) {
        require(initialPhase.isFinite())
        require(initialHistory.size == fftSize)
        require(initialHistory.all { it.isFinite() })
        if (nativeHistoryAlignment) {
            require(initialHistory.all { it == 0f }) {
                "The native excitation ring resets to zero-filled history."
            }
        }

        excitationGenerator.reset(initialPhase)
        lastPhaseTrajectorySamples = FloatArray(hopSamples)
        lastExcitationSamples = FloatArray(hopSamples)
        history.fill(0f)
        if (!nativeHistoryAlignment) initialHistory.copyInto(history)
        writeCursor = 0L
        nativeReadCursor = if (nativeHistoryAlignment) {
            nativeInitialReadCursor(fftSize, hopSamples)
        } else {
            0L
        }
        processedFrameCountValue = 0L
    }

    private companion object {
        const val NATIVE_DEFAULT_NOISE_GAIN = 0.01f
        const val NATIVE_DEFAULT_HARMONIC_GAIN = 0.1f

        /** Initial read offset stored by FUN_180128C40 at resource +0x20. */
        fun nativeInitialReadCursor(fftSize: Int, hopSamples: Int): Long {
            val blocks = (fftSize.toLong() + hopSamples.toLong() - 1L) /
                hopSamples.toLong()
            return -(blocks * hopSamples.toLong() + fftSize.toLong() / 2L)
        }

        /**
         * Mirrors FUN_180128C40's bit-mask calculation:
         * mask >= fftSize/2 - 1 + (ceil(fftSize/hopSamples) + 1)*hopSamples.
         */
        fun nativeHistoryCapacity(fftSize: Int, hopSamples: Int): Int {
            val blocks = (fftSize.toLong() + hopSamples.toLong() - 1L) /
                hopSamples.toLong()
            val largestMaskIndex = fftSize.toLong() / 2L - 1L +
                (blocks + 1L) * hopSamples.toLong()
            val requiredCapacity = largestMaskIndex + 1L
            var capacity = 1L
            while (capacity < requiredCapacity) {
                capacity = capacity shl 1
                require(capacity > 0L && capacity <= Int.MAX_VALUE.toLong()) {
                    "Native excitation history ring exceeds the supported array size."
                }
            }
            return capacity.toInt()
        }
    }
}
