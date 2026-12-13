package com.kmj.vea.engine

/**
 * Owned snapshots of the independent frame-indexed arrays copied into
 * S5RendererContext by VSM's FUN_180083F60 -> FUN_18006A050 path.
 *
 * Each native vector is copied independently: lengths are intentionally
 * not unified, and the mode-3-only arrays may be empty when renderMode != 3.
 * No native pointer, vector header, or caller-owned mutable array is retained.
 *
 * Recovered selector IDs in FUN_18009AE70 are recorded as provenance only:
 * 0x10 -> context +0x60; 0x11 -> +0xA8; 0x12 -> +0x90; 0x13 -> +0xD8.
 * These IDs are not user-facing property names.
 */
internal class S5MegpoidRegionFrameContextArrays private constructor(
    pitchContributionCents: FloatArray,
    laneAt60: FloatArray,
    laneAt90Words: IntArray,
    laneAtA8: FloatArray,
    laneAtD8Words: IntArray
) {
    private val pitch = pitchContributionCents.copyOf()
    private val source60 = laneAt60.copyOf()
    private val source90Words = laneAt90Words.copyOf()
    private val sourceA8 = laneAtA8.copyOf()
    private val sourceD8Words = laneAtD8Words.copyOf()

    val pitchFrameCount: Int get() = pitch.size
    val lane60FrameCount: Int get() = source60.size
    val lane90FrameCount: Int get() = source90Words.size
    val laneA8FrameCount: Int get() = sourceA8.size
    val laneD8FrameCount: Int get() = sourceD8Words.size

    internal fun pitchContributionAt(frameIndex: Int): Float {
        require(frameIndex in pitch.indices) {
            "Per-frame pitch contribution does not contain the requested frame."
        }
        return pitch[frameIndex]
    }

    internal fun laneAt60(frameIndex: Int): Float {
        require(frameIndex in source60.indices) {
            "S5RendererContext +0x60 lane does not contain the requested frame."
        }
        return source60[frameIndex]
    }

    internal fun laneAt90Word(frameIndex: Int): Int {
        require(frameIndex in source90Words.indices) {
            "S5RendererContext +0x90 lane does not contain the requested frame."
        }
        return source90Words[frameIndex]
    }

    internal fun laneAtA8(frameIndex: Int): Float {
        require(frameIndex in sourceA8.indices) {
            "S5RendererContext +0xA8 lane does not contain the requested frame."
        }
        return sourceA8[frameIndex]
    }

    internal fun laneAtD8Word(frameIndex: Int): Int {
        require(frameIndex in sourceD8Words.indices) {
            "S5RendererContext +0xD8 lane does not contain the requested frame."
        }
        return sourceD8Words[frameIndex]
    }

    companion object {
        /**
         * Mirrors the native vector value-copy contract at the Android
         * boundary. Every array receives its own independent backing storage.
         */
        fun snapshot(
            pitchContributionCents: FloatArray,
            laneAt60: FloatArray,
            laneAt90Words: IntArray,
            laneAtA8: FloatArray,
            laneAtD8Words: IntArray
        ): S5MegpoidRegionFrameContextArrays =
            S5MegpoidRegionFrameContextArrays(
                pitchContributionCents = pitchContributionCents,
                laneAt60 = laneAt60,
                laneAt90Words = laneAt90Words,
                laneAtA8 = laneAtA8,
                laneAtD8Words = laneAtD8Words
            )
    }
}
