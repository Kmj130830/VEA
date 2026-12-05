package com.kmj.vea.engine

/**
 * Lossless app-owned snapshot of the two 32-bit Note phoneme-position arrays
 * exposed by the VSM Note interface.
 *
 * Static VSM analysis establishes:
 * - original positions are read from a uint32 array at Note +0xD0..+0xD8;
 * - edited positions are read through a separate helper-backed uint32 view;
 * - the count is derived from a pointer difference divided by four bytes.
 *
 * The unit and reference origin are not established. These values must not
 * be converted to seconds, samples, ticks, or normalized note fractions
 * until the producer and consumer paths prove that mapping.
 *
 * Long is used as an unsigned-preserving carrier for Kotlin/Java callers:
 * every value must be in 0..0xFFFF_FFFF.
 */
data class VsmNotePhonemePositionSnapshot(
    val originalRawU32: List<Long>,
    val editedRawU32: List<Long>
) {
    init {
        require(originalRawU32.all(::isUnsignedU32)) {
            "Original phoneme positions must be preserved as unsigned 32-bit values."
        }
        require(editedRawU32.all(::isUnsignedU32)) {
            "Edited phoneme positions must be preserved as unsigned 32-bit values."
        }
    }

    val originalCount: Int
        get() = originalRawU32.size

    val editedCount: Int
        get() = editedRawU32.size

    fun originalPositionRaw(index: Int): Long = originalRawU32[index]

    fun editedPositionRaw(index: Int): Long = editedRawU32[index]

    fun copyOriginalRawU32(): LongArray = originalRawU32.toLongArray()

    fun copyEditedRawU32(): LongArray = editedRawU32.toLongArray()

    companion object {
        const val MAX_UNSIGNED_U32: Long = 0xFFFF_FFFFL

        fun isUnsignedU32(value: Long): Boolean =
            value in 0L..MAX_UNSIGNED_U32
    }
}
