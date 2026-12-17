package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * One eight-byte value read from the VSM Note vector at +0xF8.
 *
 * FUN_180148610 reads the low DWORD as a signed note-relative tick offset
 * and copies the high DWORD as a float32 value into its frame-expanded
 * output. The caller later adds that float to the Note's MIDI-pitch cents
 * baseline. The vector is exposed by VSM's Note DirectPitches API; its values
 * are cents offsets and its low word is a note-relative tick coordinate.
 *
 * [valueFloatBits] is retained raw so sentinel and non-finite payloads are
 * not normalized or lost by a Float round-trip.
 */
data class VsmNoteFrameCurvePoint(
    val tickOffset: Int,
    val valueFloatBits: Int
) {
    val valueFloat32: Float
        get() = Float.fromBits(valueFloatBits)
}

/**
 * Owned, lossless snapshot of the packed eight-byte records stored at
 * VSM Note +0xF8..+0x100.
 *
 * This is a value-only boundary: no native pointer, vector header or borrowed
 * array is retained. fromScheduledPitchPoints() maps VEA's integer cents
 * points to the vendor's float32 row layout, and expandNoteToFrames() applies
 * the recovered tempo/sample/frame coordinate conversion.
 */
class VsmNoteFrameCurveSnapshot(rawRecords: ByteArray) {
    private val ownedRecords = rawRecords.copyOf()

    init {
        require(ownedRecords.size % RECORD_BYTES == 0) {
            "VSM Note curve data must contain complete eight-byte records."
        }
    }

    val pointCount: Int
        get() = ownedRecords.size / RECORD_BYTES

    fun pointAt(index: Int): VsmNoteFrameCurvePoint {
        require(index in 0 until pointCount) {
            "VSM Note curve point index is outside the captured vector."
        }
        val buffer = ByteBuffer.wrap(ownedRecords).order(ByteOrder.LITTLE_ENDIAN)
        val offset = index * RECORD_BYTES
        return VsmNoteFrameCurvePoint(
            tickOffset = buffer.getInt(offset),
            valueFloatBits = buffer.getInt(offset + Float.SIZE_BYTES)
        )
    }

    fun copyPoints(): List<VsmNoteFrameCurvePoint> =
        List(pointCount, ::pointAt)

    /**
     * Expands this Note-local DirectPitches vector onto a caller-selected
     * native frame window.
     *
     * [frameIndexForTick] may be supplied by a caller with an already-resolved
     * frame map. The default initial value is the confirmed native
     * DAT_180358BB4 sentinel; tests/tools may override its raw bits.
     *
     * Consecutive DirectPitch points fill the half-open frame interval
     * [currentFrame, nextFrame) with the current point's float value. The
     * final point is written at its mapped frame only. Values mapped before
     * [frameStartIndex] collapse into output slot zero. The native loop stops
     * processing later points when a positive frame index runs past the end
     * of the requested window.
     */
    fun expandToFrames(
        frameStartIndex: Long,
        frameCount: Int,
        initialValueBits: Int = NATIVE_FRAME_FILL_SENTINEL_BITS,
        frameIndexForTick: (Int) -> Long
    ): FloatArray {
        require(frameStartIndex >= 0L) {
            "DirectPitches frame-window start must be non-negative."
        }
        require(frameCount > 0) {
            "DirectPitches frame-window length must be positive."
        }
        val frameEndExclusive = Math.addExact(frameStartIndex, frameCount.toLong())
        val frameEndIndex = frameEndExclusive - 1L
        val output = FloatArray(frameCount) { Float.fromBits(initialValueBits) }
        if (pointCount == 0) return output

        val mappedFrames = LongArray(pointCount)
        for (index in 0 until pointCount) {
            mappedFrames[index] = frameIndexForTick(pointAt(index).tickOffset)
            if (index > 0) {
                require(mappedFrames[index] >= mappedFrames[index - 1]) {
                    "DirectPitches tick-to-frame mapping must be non-decreasing."
                }
            }
        }

        var currentPoint = pointAt(0)
        var currentFrame = mappedFrames[0]
        var abortedByPositiveOutOfRange = false

        for (pointIndex in 1 until pointCount) {
            val nextPoint = pointAt(pointIndex)
            val nextFrame = mappedFrames[pointIndex]

            if (currentFrame < nextFrame) {
                if (currentFrame < frameStartIndex) {
                    output[0] = Float.fromBits(currentPoint.valueFloatBits)
                }

                if (currentFrame > frameEndIndex) {
                    abortedByPositiveOutOfRange = true
                    break
                }

                val firstWritable = maxOf(frameStartIndex, currentFrame)
                val endExclusive = minOf(
                    frameEndExclusive,
                    nextFrame
                )
                if (firstWritable < endExclusive) {
                    val value = Float.fromBits(currentPoint.valueFloatBits)
                    for (frame in firstWritable until endExclusive) {
                        output[(frame - frameStartIndex).toInt()] = value
                    }
                }

                if (nextFrame > frameEndExclusive) {
                    abortedByPositiveOutOfRange = true
                    break
                }
            }

            currentPoint = nextPoint
            currentFrame = nextFrame
        }

        if (!abortedByPositiveOutOfRange) {
            when {
                currentFrame < frameStartIndex ->
                    output[0] = Float.fromBits(currentPoint.valueFloatBits)
                currentFrame <= frameEndIndex ->
                    output[(currentFrame - frameStartIndex).toInt()] =
                        Float.fromBits(currentPoint.valueFloatBits)
                // A terminal point outside the requested window is skipped.
            }
        }

        return output
    }

    /**
     * Expands this DirectPitches vector using the VSM render timebase.
     *
     * [frameOriginTick] is the tick passed as the lower bound to the native
     * time integrator. [notePositionTick] is the Note-relative position added
     * to that origin by VSM. For a full-sequence render, callers normally use
     * origin zero and the scheduled note's absolute sequence tick.
     */
    fun expandNoteToFrames(
        frameStartIndex: Long,
        frameCount: Int,
        tempoMap: VsmTempoMap,
        frameOriginTick: Long,
        notePositionTick: Long
    ): FloatArray = expandToFrames(
        frameStartIndex = frameStartIndex,
        frameCount = frameCount,
        frameIndexForTick = { directPitchTickOffset ->
            VsmNoteDirectPitchFrameIndexBuilder.frameIndexForNoteTick(
                tempoMap = tempoMap,
                frameOriginTick = frameOriginTick,
                notePositionTick = notePositionTick,
                directPitchTickOffset = directPitchTickOffset
            )
        }
    )

    /** Returns an independent byte-for-byte copy of the native value rows. */
    fun copyRawRecords(): ByteArray = ownedRecords.copyOf()

    companion object {
        const val RECORD_BYTES = 8
        const val MIN_DIRECT_PITCH_CENTS = -12_800
        const val MAX_DIRECT_PITCH_CENTS = 12_800
        const val NATIVE_FRAME_FILL_SENTINEL_BITS: Int = -8_388_609

        /**
         * Converts VEA's scheduled note-relative cents points into the exact
         * DirectPitches row layout accepted by VIS_VSM_WIVSMNote_setDirectPitch:
         * signed int32 tick offset followed by float32 cents.
         */
        fun fromScheduledPitchPoints(
            points: List<VsmScheduledPitchPoint>
        ): VsmNoteFrameCurveSnapshot {
            require(points.size.toLong() * RECORD_BYTES.toLong() <= Int.MAX_VALUE.toLong()) {
                "DirectPitches records exceed the supported byte-array size."
            }
            require(points.zipWithNext().all { (left, right) -> left.tick < right.tick }) {
                "DirectPitches points must be strictly ordered by note-relative tick."
            }
            require(points.all {
                it.cents in MIN_DIRECT_PITCH_CENTS..MAX_DIRECT_PITCH_CENTS
            }) {
                "VSM DirectPitches values must be within -12800..12800 cents."
            }

            val output = ByteBuffer.allocate(points.size * RECORD_BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
            for (point in points) {
                output.putInt(point.tick)
                output.putFloat(point.cents.toFloat())
            }
            return VsmNoteFrameCurveSnapshot(output.array())
        }
    }
}
