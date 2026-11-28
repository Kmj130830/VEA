package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Byte offsets observed in S5API.dll's x86-64 FUN_180076080 stage loop.
 *
 * These offsets describe a native in-memory record, not a serialized model
 * format and not a promise that raw native pointers can be reused in Android.
 * Unread slots intentionally remain opaque.
 */
object S5ApiX64FrameStageDescriptorLayout {
    const val RECORD_SIZE_BYTES = 0x38
    const val INNER_OPERATOR_ARRAY_POINTER_OFFSET = 0x00
    const val RESIDUAL_ENABLE_FLAG_OFFSET = 0x0c
    const val RESIDUAL_VECTOR_POINTER_OFFSET = 0x18
    const val INTERMEDIATE_OPERATOR_POINTER_OFFSET = 0x20
    const val SIDE_INPUT_ARRAY_POINTER_OFFSET = 0x28
    const val TERMINAL_OPERATOR_INDIRECTION_SLOT_OFFSET = 0x30

    const val SIDE_INPUT_RECORD_SIZE_BYTES = 0x18
    const val SIDE_INPUT_ROW_STRIDE_ELEMENTS_OFFSET = 0x08
    const val SIDE_INPUT_DATA_POINTER_OFFSET = 0x10
}

/**
 * Read-only snapshot of the 0x38-byte native stage record used by
 * FUN_180076080. Pointer values are retained as opaque 64-bit bit patterns;
 * this class never dereferences them.
 *
 * Confirmed by static use in the native function:
 * - +0x00: pointer to the per-stage inner-operator pointer array;
 * - +0x0c: nonzero flag enabling the residual vector at +0x18;
 * - +0x18: residual-vector pointer;
 * - +0x20: intermediate operator object, called through vtable +0x30;
 * - +0x28: pointer to 0x18-byte side-input descriptors;
 * - +0x30: pointer to an indirection slot that yields the terminal operator;
 *   terminal dispatch is vtable +0x28 in mode 1, otherwise +0x30.
 *
 * The values at +0x08, +0x10 and any bytes not listed above are deliberately
 * not assigned semantics by this snapshot.
 */
class S5ApiX64FrameStageDescriptorSnapshot(rawRecord: ByteArray) {
    private val bytes = rawRecord.copyOf()

    init {
        require(bytes.size == S5ApiX64FrameStageDescriptorLayout.RECORD_SIZE_BYTES) {
            "S5API x64 stage descriptor snapshots must be exactly 0x38 bytes."
        }
    }

    val innerOperatorArrayPointerBits: Long
        get() = readLong(S5ApiX64FrameStageDescriptorLayout.INNER_OPERATOR_ARRAY_POINTER_OFFSET)

    val residualEnableFlag: Int
        get() = readInt(S5ApiX64FrameStageDescriptorLayout.RESIDUAL_ENABLE_FLAG_OFFSET)

    val residualEnabled: Boolean
        get() = residualEnableFlag != 0

    val residualVectorPointerBits: Long
        get() = readLong(S5ApiX64FrameStageDescriptorLayout.RESIDUAL_VECTOR_POINTER_OFFSET)

    val intermediateOperatorPointerBits: Long
        get() = readLong(S5ApiX64FrameStageDescriptorLayout.INTERMEDIATE_OPERATOR_POINTER_OFFSET)

    val sideInputArrayPointerBits: Long
        get() = readLong(S5ApiX64FrameStageDescriptorLayout.SIDE_INPUT_ARRAY_POINTER_OFFSET)

    /** This is the address of the pointer slot, not the final operator address. */
    val terminalOperatorIndirectionSlotPointerBits: Long
        get() = readLong(S5ApiX64FrameStageDescriptorLayout.TERMINAL_OPERATOR_INDIRECTION_SLOT_OFFSET)

    /** Returns a copy, including every still-opaque byte. */
    fun copyRawRecord(): ByteArray = bytes.copyOf()

    /** Returns an unclassified subrange for future evidence-backed analysis. */
    fun copyOpaqueRange(offset: Int, length: Int): ByteArray {
        require(offset >= 0 && length >= 0 && offset.toLong() + length <= bytes.size.toLong())
        return bytes.copyOfRange(offset, offset + length)
    }

    private fun readInt(offset: Int): Int =
        ByteBuffer.wrap(bytes, offset, Int.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .int

    private fun readLong(offset: Int): Long =
        ByteBuffer.wrap(bytes, offset, Long.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
            .long
}

/**
 * Read-only snapshot of one 0x18-byte side-input descriptor referenced by a
 * stage record. FUN_180060270 constructs +0x00 feature width, +0x04 row count,
 * +0x08 padded row stride (float elements), and +0x10 the base float-data
 * pointer. The +0x0c dword remains opaque.
 */
class S5ApiX64FrameSideInputDescriptorSnapshot(rawRecord: ByteArray) {
    private val bytes = rawRecord.copyOf()

    init {
        require(bytes.size == S5ApiX64FrameStageDescriptorLayout.SIDE_INPUT_RECORD_SIZE_BYTES) {
            "S5API x64 side-input descriptor snapshots must be exactly 0x18 bytes."
        }
    }

    /** Number of feature elements copied into each row by the constructor. */
    val featureWidth: Int
        get() = ByteBuffer.wrap(bytes, 0, Int.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN).int

    /** Number of rows materialized for this side-input descriptor. */
    val rowCount: Int
        get() = ByteBuffer.wrap(bytes, 4, Int.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN).int

    /** Row stride in float elements; this includes native 8-float padding. */
    val rowStrideElements: Int
        get() = ByteBuffer.wrap(
            bytes,
            S5ApiX64FrameStageDescriptorLayout.SIDE_INPUT_ROW_STRIDE_ELEMENTS_OFFSET,
            Int.SIZE_BYTES
        ).order(ByteOrder.LITTLE_ENDIAN).int

    val dataPointerBits: Long
        get() = ByteBuffer.wrap(
            bytes,
            S5ApiX64FrameStageDescriptorLayout.SIDE_INPUT_DATA_POINTER_OFFSET,
            Long.SIZE_BYTES
        ).order(ByteOrder.LITTLE_ENDIAN).long

    fun copyRawRecord(): ByteArray = bytes.copyOf()
}
