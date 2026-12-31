package com.kmj.vea.engine

/**
 * Forward real-FFT wrapper corresponding to the positive-direction
 * FUN_180040630 -> FUN_180082A30 path.
 *
 * It owns only the real-spectrum pre/postprocessing contract. The
 * direction-specific complex transform (including D700/FCA0's input/output
 * permutations and staged core) is injected as [complexKernel] and must be
 * supplied separately. This class is therefore not vendor-complete until
 * that complex kernel has been recovered and differentially verified.
 */
class S5MegpoidNativeForwardRealFftAdapter(
    override val fftSize: Int,
    private val plan: S5MegpoidNativeFftPlanDescriptorPayload,
    private val complexKernel: S5MegpoidNativeComplexDirectionKernel
) : S5MegpoidForwardRealFftKernel {
    override val binCount: Int = fftSize / 2 + 1

    init {
        require(fftSize >= 4 && fftSize % 2 == 0 &&
            (fftSize and (fftSize - 1)) == 0) {
            "The native forward real-FFT adapter currently requires a radix-2 size of at least four."
        }
        require(plan.fftSize == fftSize && plan.geometry.fftSize == fftSize) {
            "The supplied FFT plan payload belongs to a different FFT size."
        }
        require(plan.integerSchedule.size == plan.geometry.scheduleElementCount) {
            "The FFT integer schedule does not match its native allocation geometry."
        }
        require(plan.floatCoefficients.size == plan.geometry.floatElementCount) {
            "The FFT coefficient table does not match its native allocation geometry."
        }
        require(plan.integerSchedule.size >= 2 &&
            plan.integerSchedule[0] > 0 && plan.integerSchedule[1] > 0) {
            "The native real-spectrum path requires prepared schedule metadata."
        }
    }

    /**
     * Mirrors FUN_180040630 mode 0:
     * 1. copy the real frame into an N+2 Float work vector;
     * 2. execute positive-direction FUN_180082A30 split/recombination;
     * 3. move Nyquist to bin N/2, clear DC imaginary, and invert odd-bin
     *    imaginary sign bits;
     * 4. return N/2+1 interleaved complex bins.
     *
     * No windowing or normalization is applied here. Those belong to the
     * B620 phase/history and render-frame producers.
     */
    override fun transform(realFrame: FloatArray): FloatArray {
        require(realFrame.size == fftSize) {
            "The real input frame must contain exactly $fftSize samples."
        }
        require(realFrame.all { it.isFinite() }) {
            "The real input frame contains a non-finite value."
        }

        val work = FloatArray(fftSize + 2)
        realFrame.copyInto(work, endIndex = fftSize)

        S5MegpoidNativeRealSpectrumSplitJoin.transformInPlace(
            work = work,
            fftSize = fftSize,
            direction = S5MegpoidNativeFftDirection.POSITIVE,
            integerSchedule = plan.integerSchedule,
            floatCoefficients = plan.floatCoefficients,
            complexKernel = complexKernel
        )

        // FUN_180040630 positive-direction one-sided real-spectrum packing.
        work[fftSize] = work[1]
        work[fftSize + 1] = 0f
        work[1] = 0f
        for (bin in 1 until fftSize / 2) {
            work[bin * 2 + 1] = -work[bin * 2 + 1]
        }

        require(work.all { it.isFinite() }) {
            "The native forward real-spectrum wrapper produced a non-finite value."
        }
        return work
    }
}
