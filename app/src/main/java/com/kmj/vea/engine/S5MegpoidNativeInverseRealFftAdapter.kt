package com.kmj.vea.engine

/**
 * Native inverse real-FFT wrapper from FUN_180040630(param_4 != 0).
 *
 * Native order:
 * 1. Conjugate every interior one-sided imaginary bin by toggling its sign bit.
 * 2. Move Nyquist real into the packed DC-imaginary slot and clear the tail.
 * 3. Double the first N packed Float values.
 * 4. Run negative-direction FUN_180082A30 (real split, then the D700 complex core).
 *
 * The returned N-Float frame preserves the raw native wrapper scaling. The
 * outer FUN_18012c740 output converter divides this frame by N before applying
 * its frame window; that post-transform multiplier is exposed separately as
 * [postTransformScale] and applied by the overlap-add session.
 *
 * The optional alternatingBinSign flag models the separate upstream
 * FUN_18012c740 output-descriptor flag, which negates both components of odd
 * one-sided bins before this inverse wrapper.
 */
class S5MegpoidNativeInverseRealFftAdapter(
    override val fftSize: Int,
    private val plan: S5MegpoidNativeFftPlanDescriptorPayload,
    private val complexKernel: S5MegpoidNativeComplexDirectionKernel
) : S5MegpoidInverseRealFftKernel {
    override val binCount: Int = fftSize / 2 + 1

    // FUN_18012c740 divides the raw FUN_180040630 output frame by N.
    override val postTransformScale: Float
        get() = 1f / fftSize.toFloat()

    init {
        require(fftSize >= 4 && fftSize % 2 == 0 &&
            (fftSize and (fftSize - 1)) == 0) {
            "The native inverse real-FFT adapter requires a radix-2 size of at least four."
        }
        val geometry = S5MegpoidNativeFftPlanDescriptorLayout.forFftSize(fftSize)
        require(plan.fftSize == fftSize && plan.geometry.fftSize == fftSize) {
            "The supplied inverse FFT plan belongs to a different FFT size."
        }
        require(plan.integerSchedule.size == geometry.scheduleElementCount) {
            "The inverse FFT integer schedule does not match the native allocation geometry."
        }
        require(plan.floatCoefficients.size == geometry.floatElementCount) {
            "The inverse FFT coefficient table does not match the native allocation geometry."
        }
        require(plan.integerSchedule.size >= 2 &&
            plan.integerSchedule[0] > 0 && plan.integerSchedule[1] > 0) {
            "The native inverse real-spectrum path requires prepared schedule metadata."
        }
    }

    /**
     * Consumes N/2+1 interleaved complex bins and returns the raw native
     * N-sample inverse frame, before any render-window or overlap-add stage.
     */
    override fun transform(
        interleavedSpectrum: FloatArray,
        alternatingBinSign: Boolean
    ): FloatArray {
        require(interleavedSpectrum.size == fftSize + 2) {
            "The native inverse spectrum must contain exactly N+2 interleaved Float values."
        }
        require(interleavedSpectrum.all { it.isFinite() }) {
            "The native inverse spectrum contains a non-finite value."
        }

        val work = interleavedSpectrum.copyOf()

        // FUN_18012c740's optional +0x90 descriptor flag: negate real and
        // imaginary components of odd-indexed bins before the inverse call.
        if (alternatingBinSign) {
            for (bin in 1 until binCount step 2) {
                val realIndex = bin * 2
                val imaginaryIndex = realIndex + 1
                work[realIndex] = toggleFloatSignBit(work[realIndex])
                work[imaginaryIndex] = toggleFloatSignBit(work[imaginaryIndex])
            }
        }

        // FUN_180040630 inverse branch: conjugate interior bins only.
        for (bin in 1 until fftSize / 2) {
            val imaginaryIndex = bin * 2 + 1
            work[imaginaryIndex] = toggleFloatSignBit(work[imaginaryIndex])
        }

        // Repack Nyquist into the real-FFT DC pair and clear the unused tail.
        work[1] = work[fftSize]
        work[fftSize] = 0f
        work[fftSize + 1] = 0f

        // The vendor wrapper doubles all N packed values before the negative
        // real/complex transform; use x+x to preserve the native Float32 op.
        for (index in 0 until fftSize) {
            work[index] = work[index] + work[index]
        }

        S5MegpoidNativeRealSpectrumSplitJoin.transformInPlace(
            work = work,
            fftSize = fftSize,
            direction = S5MegpoidNativeFftDirection.NEGATIVE,
            integerSchedule = plan.integerSchedule,
            floatCoefficients = plan.floatCoefficients,
            complexKernel = complexKernel
        )

        val output = work.copyOfRange(0, fftSize)
        require(output.all { it.isFinite() }) {
            "The native inverse real-FFT adapter produced a non-finite sample."
        }
        return output
    }

    private fun toggleFloatSignBit(value: Float): Float =
        Float.fromBits(value.toRawBits() xor Int.MIN_VALUE)
}
