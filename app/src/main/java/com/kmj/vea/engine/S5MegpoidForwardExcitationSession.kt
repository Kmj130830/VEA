package com.kmj.vea.engine

/**
 * Stateful bridge from periodic/noise excitation chunks to one-sided complex
 * spectra. It keeps the excitation generator, circular sample history and
 * forward FFT in one utterance-local object.
 *
 * The caller supplies hopSamples and the complete FFT window explicitly.
 * AI Megpoid's model has a 1024-point FFT and a 320-sample output block, but
 * the static trace does not yet prove that the input excitation hop equals the
 * final output block size. Do not silently infer one from the other.
 *
 * initialHistory is chronological [oldest..newest], with exactly fftSize
 * samples. The default is zero history as a deterministic startup policy;
 * live native parity still requires checking the vendor constructor state and
 * the frame-validity gate.
 */
class S5MegpoidForwardExcitationSession internal constructor(
    private val excitationGenerator: S5MegpoidExcitationGenerator,
    val fftSize: Int,
    val hopSamples: Int,
    frameWindow: FloatArray,
    initialHistory: FloatArray = FloatArray(fftSize),
    private val nativeHistoryAlignment: Boolean = false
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
     * Generates exactly one hop, appends it to circular history, reads the
     * chronological N-sample frame beginning at the next-write cursor,
     * applies the explicit window, then runs the real forward FFT.
     *
     * The returned spectrum has N/2+1 interleaved complex bins. It is an
     * excitation spectrum only; no claim is made that it is the model's final
     * output spectrum or the missing eight-plane active neural output.
     */
    @Synchronized
    fun processFrame(
        targetF0: Float,
        targetNoiseGain: Float,
        targetHarmonicGain: Float
    ): FloatArray {
        require(targetF0.isFinite() && targetF0 >= 0f) {
            "Target F0 must be a finite non-negative value."
        }
        require(targetNoiseGain.isFinite() && targetHarmonicGain.isFinite()) {
            "Excitation gains must be finite."
        }
        check(processedFrameCountValue < Long.MAX_VALUE) {
            "Excitation frame counter overflowed."
        }

        val chunk = excitationGenerator.generate(
            sampleCount = hopSamples,
            targetF0 = targetF0,
            targetNoiseGain = targetNoiseGain,
            targetHarmonicGain = targetHarmonicGain
        )
        for (sample in chunk) {
            history[(writeCursor.toInt() and historyMask)] = sample
            writeCursor++
        }

        // Native S5API keeps independent write and frame-read cursors. Its
        // frame starts at -(ceil(fftSize / hop) * hop + fftSize / 2), while
        // the generic mode reads the most recent fftSize samples.
        val frameStart = if (nativeHistoryAlignment) nativeReadCursor else writeCursor
        val windowedFrame = FloatArray(fftSize) { index ->
            history[((frameStart + index).toInt() and historyMask)] * window[index]
        }
        if (nativeHistoryAlignment) nativeReadCursor += hopSamples.toLong()
        require(windowedFrame.all { it.isFinite() }) {
            "Windowed excitation frame contains a non-finite sample."
        }

        val spectrum = fft.transform(windowedFrame)
        processedFrameCountValue++
        return spectrum
    }

    /** Returns the latest fftSize samples in chronological order. */
    @Synchronized
    fun copyHistoryOldestToNewest(): FloatArray {
        val start = writeCursor - fftSize.toLong()
        return FloatArray(fftSize) { index ->
            history[((start + index).toInt() and historyMask)]
        }
    }

    /** Resets excitation dynamics, ring storage, and the native frame cursor. */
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
        fun nativeInitialReadCursor(fftSize: Int, hopSamples: Int): Long {
            val blocks = (fftSize.toLong() + hopSamples.toLong() - 1L) /
                hopSamples.toLong()
            return -(blocks * hopSamples.toLong() + fftSize.toLong() / 2L)
        }

        fun nativeHistoryCapacity(fftSize: Int, hopSamples: Int): Int {
            val blocks = (fftSize.toLong() + hopSamples.toLong() - 1L) /
                hopSamples.toLong()
            val minimum = fftSize.toLong() / 2L +
                (blocks + 1L) * hopSamples.toLong()
            require(minimum in 1L..(1L shl 30)) {
                "Native excitation history exceeds the supported array size."
            }
            var capacity = 1L
            while (capacity < minimum) capacity = capacity shl 1
            return capacity.toInt()
        }
    }
}
