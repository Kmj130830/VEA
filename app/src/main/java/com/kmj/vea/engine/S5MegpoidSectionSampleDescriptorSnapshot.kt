package com.kmj.vea.engine

/**
 * Owned value snapshot of one 0x28-byte Section descriptor's relevant fields.
 *
 * Native FUN_1801454A0 copies the descriptor's float vector before using it.
 * This Android object mirrors that ownership boundary and never retains a
 * native pointer or mutable caller-owned array.
 *
 * The native integer at descriptor +0x04 is preserved as a position scale,
 * not renamed to a sample count. The float at +0x08 is supplied after the
 * render-context amplitude multiplier has been applied.
 */
internal class S5MegpoidSectionSampleDescriptorSnapshot(
    val nativeFlagByte: Int,
    val sectionPositionScale: Int,
    effectiveAmplitude: Float,
    sectionSamples: FloatArray
) {
    private val effectiveAmplitudeBits =
        java.lang.Float.floatToRawIntBits(effectiveAmplitude)
    private val ownedSectionSamples = sectionSamples.copyOf()

    init {
        require(nativeFlagByte in 0..0xFF) {
            "The native Section descriptor flag must fit in one byte."
        }
        require(ownedSectionSamples.size >= 2) {
            "Scalar Section interpolation requires at least two adjacent samples."
        }
    }

    /** Returns the descriptor amplitude with its original IEEE-754 bits. */
    val effectiveAmplitude: Float
        get() = java.lang.Float.intBitsToFloat(effectiveAmplitudeBits)

    val sectionSampleCount: Int
        get() = ownedSectionSamples.size

    /** Returns an independent copy of the copied native sample vector. */
    fun copySectionSamples(): FloatArray = ownedSectionSamples.copyOf()

    /**
     * Reproduces the sample lookup before FUN_180099010.
     *
     * Native float32 order:
     *   position = (float(frameIndexWithinSegment) / float(segmentFrameCount))
     *              * float(sectionPositionScale)
     *   index = CVTTSS2SI(position)  // truncation toward zero
     *   fraction = position - float(index)
     *
     * The native loop supplies indices in [0, segmentFrameCount). This
     * boundary validates the resulting adjacent-sample window before
     * reading the owned Android array.
     */
    fun interpolateAtSegmentFrame(
        frameIndexWithinSegment: Int,
        segmentFrameCount: Int
    ): Float {
        require(segmentFrameCount >= 2) {
            "The native adjusted segment frame count must be at least two."
        }
        require(frameIndexWithinSegment in 0 until segmentFrameCount) {
            "The frame index must belong to the supplied native segment."
        }

        val normalizedFramePosition =
            frameIndexWithinSegment.toFloat() / segmentFrameCount.toFloat()
        val sectionPosition =
            normalizedFramePosition * sectionPositionScale.toFloat()

        require(sectionPosition.isFinite() && sectionPosition >= 0.0f) {
            "The native Section sample coordinate must be finite and non-negative."
        }

        val sampleIndex = sectionPosition.toInt()
        require(sampleIndex < ownedSectionSamples.lastIndex) {
            "The native Section sample coordinate has no adjacent right-hand sample."
        }

        val fraction = sectionPosition - sampleIndex.toFloat()
        return S5MegpoidScalarSectionInterpolator.interpolate(
            start = ownedSectionSamples[sampleIndex],
            end = ownedSectionSamples[sampleIndex + 1],
            fraction = fraction
        )
    }
}
