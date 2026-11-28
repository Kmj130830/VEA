package com.kmj.vea.engine

/**
 * The data layout used by S5::BlockMatrix16 and S5::BlockMatrix32.
 *
 * The native constructors FUN_18004f0a0 (16-bit storage) and FUN_18004f220
 * (32-bit storage) partition rows into blocks of 96. A partial final block is
 * rounded up to 32, 64 or 96 rows. Within each block, columns are stored as
 * contiguous row slices.
 *
 * Native fields:
 *   +0x08 = rowCount
 *   +0x0c = columnCount
 *   +0x10 = blockCount
 *   +0x14 = lastBlockBaseRow
 *   +0x18 = lastBlockWidth
 *   +0x20 = backing storage
 *
 * The +0x28 and +0x30 vtable operations dispatch separate native kernels.
 * This class ports only the verified storage geometry and typed value writes;
 * it does not invent those kernel semantics.
 */
class S5ApiBlockMatrixLayout private constructor(
    val rowCount: Int,
    val columnCount: Int,
    val blockCount: Int,
    val lastBlockBaseRow: Int,
    val lastBlockWidth: Int,
    val allocatedElements: Int
) {
    /**
     * Returns the exact storage element offset used by native setters.
     *
     * offset = blockIndex * columnCount * 96
     *        + rowWithinBlock
     *        + columnIndex * activeBlockWidth
     */
    fun elementOffset(rowIndex: Int, columnIndex: Int): Int {
        require(rowIndex in 0 until rowCount) {
            "Block-matrix row index is outside the native row count."
        }
        require(columnIndex in 0 until columnCount) {
            "Block-matrix column index is outside the native column count."
        }

        val blockIndex = rowIndex / ROWS_PER_BLOCK
        val rowWithinBlock = rowIndex % ROWS_PER_BLOCK
        val activeBlockWidth =
            if (blockIndex == blockCount - 1) lastBlockWidth else ROWS_PER_BLOCK
        val offset =
            blockIndex.toLong() * columnCount.toLong() * ROWS_PER_BLOCK.toLong() +
            rowWithinBlock.toLong() +
            columnIndex.toLong() * activeBlockWidth.toLong()

        check(offset >= 0L && offset < allocatedElements.toLong()) {
            "Computed block-matrix offset is outside its allocated storage."
        }
        return offset.toInt()
    }

    companion object {
        const val ROWS_PER_BLOCK = 96
        const val MIN_TAIL_BLOCK = 32
        const val MID_TAIL_BLOCK = 64
        const val MAX_TAIL_BLOCK = 96

        fun fromNativeDimensions(rowCount: Int, columnCount: Int): S5ApiBlockMatrixLayout {
            require(rowCount > 0 && columnCount > 0) {
                "Native block-matrix dimensions must be positive."
            }

            val fullBlocks = rowCount / ROWS_PER_BLOCK
            val remainder = rowCount % ROWS_PER_BLOCK
            val blockCountLong = fullBlocks.toLong() + if (remainder == 0) 0L else 1L
            require(blockCountLong in 1..Int.MAX_VALUE.toLong()) {
                "Native block-matrix block count is outside the supported range."
            }

            val tailWidth = when {
                remainder == 0 -> ROWS_PER_BLOCK
                remainder <= MIN_TAIL_BLOCK -> MIN_TAIL_BLOCK
                remainder <= MID_TAIL_BLOCK -> MID_TAIL_BLOCK
                else -> MAX_TAIL_BLOCK
            }
            val tailBase = (blockCountLong - 1L) * ROWS_PER_BLOCK.toLong()
            val allocated = (
                (blockCountLong - 1L) * ROWS_PER_BLOCK.toLong() +
                    tailWidth.toLong()
                ) * columnCount.toLong()

            require(tailBase <= Int.MAX_VALUE.toLong()) {
                "Native block-matrix tail base exceeds the supported range."
            }
            require(allocated in 1..Int.MAX_VALUE.toLong()) {
                "Native block-matrix storage exceeds the supported array limit."
            }

            return S5ApiBlockMatrixLayout(
                rowCount = rowCount,
                columnCount = columnCount,
                blockCount = blockCountLong.toInt(),
                lastBlockBaseRow = tailBase.toInt(),
                lastBlockWidth = tailWidth,
                allocatedElements = allocated.toInt()
            )
        }
    }
}

/** A float-to-float mapper used by the native BlockMatrix32 +0x18 setter. */
fun interface S5ApiBlockMatrixFloat32Mapper {
    fun map(value: Float): Float
}

/** The native BlockMatrix16 +0x20 callback returns one raw 16-bit storage value. */
fun interface S5ApiBlockMatrixFloat16Encoder {
    fun encodeToBits(value: Float): Short
}

/**
 * Android-owned float32 BlockMatrix storage matching the native BlockMatrix32
 * allocation and setter offsets. Values are not transposed or flattened into
 * a conventional row-major matrix.
 */
class S5ApiBlockMatrix32(
    rowCount: Int,
    columnCount: Int
) {
    val layout: S5ApiBlockMatrixLayout =
        S5ApiBlockMatrixLayout.fromNativeDimensions(rowCount, columnCount)

    private val storage = FloatArray(layout.allocatedElements)

    /** Native direct setter at vtable +0x20 (FUN_1800788e0). */
    fun setValue(rowIndex: Int, columnIndex: Int, value: Float) {
        require(value.isFinite()) { "BlockMatrix32 value must be finite." }
        storage[layout.elementOffset(rowIndex, columnIndex)] = value
    }

    /** Native mapped setter at vtable +0x18 (FUN_180078930). */
    fun setMappedValue(
        rowIndex: Int,
        columnIndex: Int,
        value: Float,
        mapper: S5ApiBlockMatrixFloat32Mapper
    ) {
        require(value.isFinite()) { "BlockMatrix32 source value must be finite." }
        val mapped = mapper.map(value)
        require(mapped.isFinite()) { "BlockMatrix32 mapper returned a non-finite value." }
        storage[layout.elementOffset(rowIndex, columnIndex)] = mapped
    }

    fun valueAt(rowIndex: Int, columnIndex: Int): Float =
        storage[layout.elementOffset(rowIndex, columnIndex)]

    /**
     * Runs the native block iteration for either BlockMatrix32 virtual
     * operation (+0x28 or +0x30). The selected kernel context supplies the
     * corresponding full-block and 32/64-row tail function pointers.
     */
    fun dispatch(
        input: FloatArray,
        output: FloatArray,
        slot: S5ApiBlockMatrixVtableSlot,
        kernelContext: S5ApiBlockMatrix32KernelContext
    ) {
        S5ApiBlockMatrixBlockDispatcher.dispatchFloat32(
            layout = layout,
            weightStorage = storage,
            input = input,
            output = output,
            kernels = kernelContext.forVtable(slot)
        )
    }

    /** Returns the exact block-ordered float32 backing data. */
    fun copyStorage(): FloatArray = storage.copyOf()
}

/**
 * Android-owned 16-bit BlockMatrix storage matching the native BlockMatrix16
 * allocation and setter offsets. The native float-to-16-bit callback is
 * injected; this class does not assume an IEEE binary16 conversion policy
 * without that callback.
 */
class S5ApiBlockMatrix16(
    rowCount: Int,
    columnCount: Int
) {
    val layout: S5ApiBlockMatrixLayout =
        S5ApiBlockMatrixLayout.fromNativeDimensions(rowCount, columnCount)

    private val storage = ShortArray(layout.allocatedElements)

    /** Native direct 16-bit setter at vtable +0x18 (FUN_1800787d0). */
    fun setRawBits(rowIndex: Int, columnIndex: Int, valueBits: Short) {
        storage[layout.elementOffset(rowIndex, columnIndex)] = valueBits
    }

    /** Native mapped setter at vtable +0x20 (FUN_180078750). */
    fun setMappedValue(
        rowIndex: Int,
        columnIndex: Int,
        value: Float,
        encoder: S5ApiBlockMatrixFloat16Encoder
    ) {
        require(value.isFinite()) { "BlockMatrix16 source value must be finite." }
        storage[layout.elementOffset(rowIndex, columnIndex)] = encoder.encodeToBits(value)
    }

    fun rawBitsAt(rowIndex: Int, columnIndex: Int): Short =
        storage[layout.elementOffset(rowIndex, columnIndex)]

    /**
     * Runs the native block iteration for either BlockMatrix16 virtual
     * operation (+0x28 or +0x30). The selected kernel context supplies the
     * corresponding full-block and 32/64-row tail function pointers.
     */
    fun dispatch(
        input: FloatArray,
        output: FloatArray,
        slot: S5ApiBlockMatrixVtableSlot,
        kernelContext: S5ApiBlockMatrix16KernelContext
    ) {
        S5ApiBlockMatrixBlockDispatcher.dispatchFloat16(
            layout = layout,
            weightStorage = storage,
            input = input,
            output = output,
            kernels = kernelContext.forVtable(slot)
        )
    }

    /** Returns the exact block-ordered raw 16-bit backing data. */
    fun copyStorage(): ShortArray = storage.copyOf()
}
