package com.kmj.vea.engine

/**
 * Ports the two-float theta/F0 history ring in FUN_1800C7AD0.
 *
 * Native ring length is root word +0x180 plus one. Each frame stores
 * [thetaCentre, currentF0] at the current cursor, increments/wraps the cursor,
 * then reads:
 * - F0 from cursor - delay - 1;
 * - theta from cursor - delay when +0x1F71 is set and +0xDB2 is clear;
 * - theta from cursor - delay - 1 otherwise.
 *
 * Inputs should be the raw midpoint phase after any upstream phase-track
 * override. This ring does not implement the separate FUN_18012B310 route.
 */
class S5MegpoidThetaCenterHistoryBuffer(
    val historyDelayFrames: Int
) {
    private val slotCount: Int
    private val thetaHistory: FloatArray
    private val frequencyHistory: FloatArray

    /** Next native slot to be written. */
    var writeCursor: Int = 0
        private set

    init {
        require(historyDelayFrames >= 0) { "Theta history delay must be non-negative." }
        val count = historyDelayFrames.toLong() + 1L
        require(count <= Int.MAX_VALUE.toLong()) {
            "Theta history ring exceeds the supported array size."
        }
        slotCount = count.toInt()
        thetaHistory = FloatArray(slotCount)
        frequencyHistory = FloatArray(slotCount)
    }

    @Synchronized
    fun appendAndSelect(
        rawThetaCenterRadians: Float,
        currentFrequencyHz: Float,
        phaseHistoryFlagAt1F71: Boolean,
        phaseOverrideFlagAtDb2: Boolean
    ): S5MegpoidDelayedThetaCenterFrame {
        require(rawThetaCenterRadians.isFinite()) {
            "Raw theta centre must be finite."
        }
        require(currentFrequencyHz.isFinite() && currentFrequencyHz >= 0f) {
            "Current F0 must be finite and non-negative."
        }

        val writtenSlot = writeCursor
        thetaHistory[writtenSlot] = rawThetaCenterRadians
        frequencyHistory[writtenSlot] = currentFrequencyHz
        writeCursor = (writtenSlot + 1) % slotCount

        val frequencySlot = wrapIndex(
            writeCursor - historyDelayFrames - 1
        )
        val useOneFrameNewerTheta = phaseHistoryFlagAt1F71 &&
            !phaseOverrideFlagAtDb2
        val thetaSlot = if (useOneFrameNewerTheta) {
            wrapIndex(writeCursor - historyDelayFrames)
        } else {
            frequencySlot
        }

        return S5MegpoidDelayedThetaCenterFrame(
            thetaCenterRadians = thetaHistory[thetaSlot],
            fundamentalFrequencyHz = frequencyHistory[frequencySlot],
            writtenSlot = writtenSlot,
            thetaReadSlot = thetaSlot,
            frequencyReadSlot = frequencySlot,
            phaseHistoryFlagAt1F71 = phaseHistoryFlagAt1F71,
            phaseOverrideFlagAtDb2 = phaseOverrideFlagAtDb2
        )
    }

    @Synchronized
    fun reset() {
        thetaHistory.fill(0f)
        frequencyHistory.fill(0f)
        writeCursor = 0
    }

    @Synchronized
    fun copyThetaHistory(): FloatArray = thetaHistory.copyOf()

    @Synchronized
    fun copyFrequencyHistory(): FloatArray = frequencyHistory.copyOf()

    private fun wrapIndex(index: Int): Int {
        val wrapped = index % slotCount
        return if (wrapped < 0) wrapped + slotCount else wrapped
    }
}

/** Selected pair after one native theta/F0 ring write. */
data class S5MegpoidDelayedThetaCenterFrame(
    val thetaCenterRadians: Float,
    val fundamentalFrequencyHz: Float,
    val writtenSlot: Int,
    val thetaReadSlot: Int,
    val frequencyReadSlot: Int,
    val phaseHistoryFlagAt1F71: Boolean,
    val phaseOverrideFlagAtDb2: Boolean
)
