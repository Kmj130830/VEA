package com.kmj.vea.engine

/**
 * Exact call-site routing for FUN_18007E820 as observed in
 * FUN_18007FFF0 (128-point path) and FUN_1800800C0 (512-point path).
 *
 * Offsets are expressed in Float elements after converting the native byte
 * offsets. This describes E820 calls only; E140 and other stage calls remain
 * separate operations and must not be silently folded into this plan.
 */
data class S5MegpoidNativeFftThirtyTwoFloatStageCall(
    val workOffsetFloats: Int,
    val coefficientOffsetFloats: Int
)

object S5MegpoidNativeFftThirtyTwoFloatStagePlan {
    private const val FLOAT_BYTES = Float.SIZE_BYTES

    /**
     * [param2] is FUN_1800800C0's second argument. Zero selects the extra
     * E820 call at workspace byte offset +0x780; nonzero selects E140 there.
     * The 128-point FUN_18007FFF0 caller has no equivalent argument, so pass
     * null for 128 and an explicit value for 512.
     */
    fun build(
        fftSize: Int,
        param2: Int? = null
    ): List<S5MegpoidNativeFftThirtyTwoFloatStageCall> {
        require(fftSize == 128 || fftSize == 512) {
            "The recovered E820 call routing is currently verified only for 128- and 512-point paths."
        }

        val quarterSize = fftSize / 4
        val coefficientOffset = S5MegpoidNativeFftThirtyTwoFloatStageKernel
            .coefficientOffsetForQuarterSize(quarterSize)

        val workByteOffsets = if (fftSize == 128) {
            require(param2 == null) {
                "FUN_18007FFF0 has no second mode argument for the 128-point E820 call."
            }
            intArrayOf(0x80)
        } else {
            val mode = requireNotNull(param2) {
                "The 512-point FUN_1800800C0 call requires its native second argument."
            }
            buildList {
                add(0x80)
                add(0x280)
                add(0x380)
                add(0x480)
                if (mode == 0) add(0x780)
                add(0x680)
            }.toIntArray()
        }

        return workByteOffsets.map { byteOffset ->
            require(byteOffset % FLOAT_BYTES == 0)
            S5MegpoidNativeFftThirtyTwoFloatStageCall(
                workOffsetFloats = byteOffset / FLOAT_BYTES,
                coefficientOffsetFloats = coefficientOffset
            )
        }
    }
}
