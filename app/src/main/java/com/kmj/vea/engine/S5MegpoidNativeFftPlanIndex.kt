package com.kmj.vea.engine

/**
 * Reproduces the positive signed-int path of FUN_18007A000.
 *
 * The native helper returns the index of the highest set bit in a positive
 * FFT-size argument. That value selects the size-specific executor table
 * entry in FUN_180040630.
 *
 * This helper intentionally accepts only positive Int sizes. The native
 * routine has additional bit-scan behavior for zero and unsigned values with
 * the sign bit set, but those values are not valid FFT geometries here.
 */
object S5MegpoidNativeFftPlanIndex {
    fun fromFftSize(fftSize: Int): Int {
        require(fftSize > 0) {
            "Native FFT plan lookup requires a positive signed FFT size."
        }
        return 31 - Integer.numberOfLeadingZeros(fftSize)
    }
}
