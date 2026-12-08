package com.kmj.vea.engine

/**
 * Stateful bridge from periodic/noise excitation chunks to one-sided complex
 * spectra. Native AI Megpoid uses the independent write/read cursors recovered
 * from FUN_18012B150; generic callers may retain the simpler trailing-window
 * alignment.
 *
 * In native mode the circular capacity and initial frame-read offset are
 * derived from FUN_180128C40. initialHistory is chronological [oldest..newest]
 * and is placed before sample position zero. The native default is zero
 * prehistory. The native Megpoid factory supplies hop from root +0x0C and
 * FFT/window size from root +0x04.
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
    private val historyMask = historyCapacity.toLong() - 1L
    private val history = FloatArray(historyCapacity)
    private val initialFrameReadCursor = if (nativeHistoryAlignment) {
        nativeInitialFrameReadCursor(fftSize, hopSamples)
    } else {
        0L
    }

    private var writeCursor = 0L
    private var frameReadCursor = initialFrameReadCursor
    private var processedFrameCountValue = 0L

    internal val historyCapacityForTesting: Int
        get() = historyCapacity

    internal val writeCursorForTesting: Long
        @Synchronized get() = writeCursor

    internal val readCursorForTesting: Long
        @Synchronized get() = if (nativeHistoryAlignment) frameReadCursor else writeCursor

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
            seedNativePrehistory(initialHistory)
        } else {
            initialHistory.copyInto(history)
        }
    }

    val processedFrameCount: Long
        @Synchronized get() = processedFrameCountValue

    /**
     * Generates one hop, writes at the sample cursor, reads the selected
     * fftSize frame, applies the window and runs the real forward FFT. Native
     * mode deliberately starts the frame cursor in negative prehistory, so
     * early frames can be silent while the generated ring fills.
     *
     * The result is an excitation spectrum, not the model's final spectrum.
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
        check(writeCursor <= Long.MAX_VALUE - hopSamples.toLong())
        if (nativeHistoryAlignment) {
            check(frameReadCursor <= Long.MAX_VALUE - hopSamples.toLong())
        }

        val chunk = excitationGenerator.generate(
            sampleCount = hopSamples,
            targetF0 = targetF0,
            targetNoiseGain = targetNoiseGain,
            targetHarmonicGain = targetHarmonicGain
        )
        for (sample in chunk) {
            history[ringIndex(writeCursor)] = sample
            writeCursor++
        }

        val frameStart = if (nativeHistoryAlignment) frameReadCursor else writeCursor
        val windowedFrame = FloatArray(fftSize) { index ->
            history[ringIndex(frameStart + index.toLong())] * window[index]
        }
        require(windowedFrame.all { it.isFinite() }) {
            "Windowed excitation frame contains a non-finite sample."
        }

        val spectrum = fft.transform(windowedFrame)
        if (nativeHistoryAlignment) frameReadCursor += hopSamples.toLong()
        processedFrameCountValue++
        return spectrum
    }

    /** Returns the latest fftSize samples in chronological order. */
    @Synchronized
    fun copyHistoryOldestToNewest(): FloatArray =
        FloatArray(fftSize) { index ->
            history[ringIndex(writeCursor - fftSize.toLong() + index.toLong())]
        }

    /** Resets the generator, ring storage, cursors and selected prehistory. */
    @Synchronized
    fun reset(
        initialPhase: Float = 0f,
        initialHistory: FloatArray = FloatArray(fftSize)
    ) {
        require(initialPhase.isFinite())
        require(initialHistory.size == fftSize)
        require(initialHistory.all { it.isFinite() })
        excitationGenerator.reset(initialPhase)
        history.fill(0f)
        if (nativeHistoryAlignment) {
            seedNativePrehistory(initialHistory)
        } else {
            initialHistory.copyInto(history)
        }
        writeCursor = 0L
        frameReadCursor = initialFrameReadCursor
        processedFrameCountValue = 0L
    }

    private fun seedNativePrehistory(values: FloatArray) {
        for (index in values.indices) {
            val samplePosition = index.toLong() - fftSize.toLong()
            history[ringIndex(samplePosition)] = values[index]
        }
    }

    private fun ringIndex(samplePosition: Long): Int =
        (samplePosition and historyMask).toInt()

    private companion object {
        /**
         * Mirrors FUN_180128C40's mask calculation:
         * mask >= fftSize/2 - 1 + (ceil(fftSize/hopSamples) + 1) * hopSamples.
         */
        fun nativeHistoryCapacity(fftSize: Int, hopSamples: Int): Int {
            val framesToCover = (fftSize.toLong() + hopSamples.toLong() - 1L) /
                hopSamples.toLong()
            val largestMaskIndex = fftSize.toLong() / 2L - 1L +
                (framesToCover + 1L) * hopSamples.toLong()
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

        /** Mirrors the negative startup read offset stored at resource +0x20. */
        fun nativeInitialFrameReadCursor(fftSize: Int, hopSamples: Int): Long {
            val framesToCover = (fftSize.toLong() + hopSamples.toLong() - 1L) /
                hopSamples.toLong()
            return -(framesToCover * hopSamples.toLong() + fftSize.toLong() / 2L)
        }
    }
}
