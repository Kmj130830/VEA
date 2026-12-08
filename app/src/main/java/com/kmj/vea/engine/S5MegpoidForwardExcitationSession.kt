package com.kmj.vea.engine

/**
 * Stateful bridge from periodic/noise excitation chunks to one-sided complex
 * spectra, using the same independent write/read cursors as S5API's native
 * FUN_18012B150 transform state.
 *
 * The native constructor derives a power-of-two circular history capacity
 * from fftSize and hopSamples. It writes each excitation chunk at writeCursor,
 * but reads its FFT window from a separate frameReadCursor initially set to
 * -(ceil(fftSize / hopSamples) * hopSamples + fftSize / 2). That initial
 * offset is observable in FUN_180128C40 and is part of native frame timing.
 *
 * initialHistory is chronological [oldest..newest] and is placed at sample
 * positions [-fftSize, -1]. The native default is an all-zero prehistory.
 * Hop length is supplied from runtime root +0x0C and FFT/window length from
 * root +0x04 for the normal AI Megpoid path.
 */
class S5MegpoidForwardExcitationSession internal constructor(
    private val excitationGenerator: S5MegpoidExcitationGenerator,
    val fftSize: Int,
    val hopSamples: Int,
    frameWindow: FloatArray,
    initialHistory: FloatArray = FloatArray(fftSize)
) {
    private val fft = S5MegpoidForwardRealFft(fftSize)
    private val window = frameWindow.copyOf()
    private val historyMask: Long
    private val history: FloatArray
    private val initialFrameReadCursor: Long

    private var writeCursor = 0L
    private var frameReadCursor = 0L
    private var processedFrameCountValue = 0L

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

        history = FloatArray(nativeHistoryCapacity(fftSize, hopSamples))
        historyMask = history.size.toLong() - 1L
        initialFrameReadCursor = nativeInitialFrameReadCursor(fftSize, hopSamples)
        seedInitialHistory(initialHistory)
        frameReadCursor = initialFrameReadCursor
    }

    val processedFrameCount: Long
        @Synchronized get() = processedFrameCountValue

    /**
     * Generates one native-sized hop, writes it at the independent sample
     * cursor, reads the delayed FFT window, applies the frame window, then
     * runs the real forward FFT. The initial frames may be silent because
     * native frameReadCursor intentionally begins before the written audio.
     *
     * The returned spectrum is excitation-only; it is not the neural model's
     * final complex spectrum or the missing active neural output.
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
        check(frameReadCursor <= Long.MAX_VALUE - hopSamples.toLong())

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

        val windowedFrame = FloatArray(fftSize) { index ->
            history[ringIndex(frameReadCursor + index.toLong())] * window[index]
        }
        require(windowedFrame.all { it.isFinite() }) {
            "Windowed excitation frame contains a non-finite sample."
        }

        val spectrum = fft.transform(windowedFrame)
        frameReadCursor += hopSamples.toLong()
        processedFrameCountValue++
        return spectrum
    }

    /** Returns the latest fftSize samples, independent of the FFT read cursor. */
    @Synchronized
    fun copyHistoryOldestToNewest(): FloatArray =
        FloatArray(fftSize) { index ->
            history[ringIndex(writeCursor - fftSize.toLong() + index.toLong())]
        }

    /** Resets the generator, zeroed circular storage, cursors and prehistory. */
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
        seedInitialHistory(initialHistory)
        writeCursor = 0L
        frameReadCursor = initialFrameReadCursor
        processedFrameCountValue = 0L
    }

    private fun seedInitialHistory(values: FloatArray) {
        for (index in values.indices) {
            val samplePosition = index.toLong() - fftSize.toLong()
            history[ringIndex(samplePosition)] = values[index]
        }
    }

    private fun ringIndex(samplePosition: Long): Int =
        (samplePosition and historyMask).toInt()

    private companion object {
        /**
         * Mirrors FUN_180128C40's bit-mask calculation:
         * mask >= fftSize/2 - 1 + (ceil(fftSize/hopSamples) + 1) * hopSamples.
         */
        fun nativeHistoryCapacity(fftSize: Int, hopSamples: Int): Int {
            val framesToCover = (fftSize.toLong() + hopSamples - 1L) /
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
            val framesToCover = (fftSize.toLong() + hopSamples - 1L) /
                hopSamples.toLong()
            return -(framesToCover * hopSamples.toLong() + fftSize.toLong() / 2L)
        }
    }
}
