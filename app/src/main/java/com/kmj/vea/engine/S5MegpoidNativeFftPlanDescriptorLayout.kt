package com.kmj.vea.engine

import kotlin.math.sqrt

/**
 * Describes the two aligned allocations made by FUN_18004EC80 for one FFT size.
 *
 * This is storage geometry only. It does not allocate either buffer or assign
 * semantics to the integer schedule values produced by FUN_180082220.
 */
object S5MegpoidNativeFftPlanDescriptorLayout {
    const val ENTRY_SIZE_BYTES = 0x18
    const val SCHEDULE_BUFFER_POINTER_OFFSET_BYTES = 0x08
    const val FLOAT_BUFFER_POINTER_OFFSET_BYTES = 0x10
    const val BUFFER_ALIGNMENT_BYTES = 0x20
    const val FLOAT_BYTES = Float.SIZE_BYTES
    const val INT_BYTES = Int.SIZE_BYTES

    fun forFftSize(fftSize: Int): S5MegpoidNativeFftPlanDescriptorGeometry {
        require(fftSize >= 2 && (fftSize and (fftSize - 1)) == 0) {
            "Native FFT plan descriptor requires a power-of-two FFT size of at least two."
        }

        val halfSize = fftSize ushr 1
        val scheduleElementCount = (sqrt(halfSize.toDouble()) + 2.0).toInt()
        val floatElementCount = halfSize

        return S5MegpoidNativeFftPlanDescriptorGeometry(
            fftSize = fftSize,
            entrySizeBytes = ENTRY_SIZE_BYTES,
            scheduleElementCount = scheduleElementCount,
            scheduleBufferBytes = Math.multiplyExact(scheduleElementCount, INT_BYTES),
            floatElementCount = floatElementCount,
            floatBufferBytes = Math.multiplyExact(floatElementCount, FLOAT_BYTES),
            bufferAlignmentBytes = BUFFER_ALIGNMENT_BYTES
        )
    }
}

data class S5MegpoidNativeFftPlanDescriptorGeometry(
    val fftSize: Int,
    val entrySizeBytes: Int,
    val scheduleElementCount: Int,
    val scheduleBufferBytes: Int,
    val floatElementCount: Int,
    val floatBufferBytes: Int,
    val bufferAlignmentBytes: Int
)
