package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * One eight-byte value read from the VSM Note vector at +0xF8.
 *
 * FUN_180148610 reads the low DWORD as a signed note-relative tick offset
 * and copies the high DWORD as a float32 value into its frame-expanded
 * output. The caller later adds that float to the Note's MIDI-pitch cents
 * baseline. The vector is exposed by VSM's Note DirectPitches API; its write/rounding semantics are not assigned here.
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
 * array is retained. It does not yet convert ticks to frames or claim that
 * the source is identical to VEA's editable PitchPoint list.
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

    /** Returns an independent byte-for-byte copy of the native value rows. */
    fun copyRawRecords(): ByteArray = ownedRecords.copyOf()

    companion object {
        const val RECORD_BYTES = 8
        const val MIN_DIRECT_PITCH_CENTS = -12_800
        const val MAX_DIRECT_PITCH_CENTS = 12_800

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
