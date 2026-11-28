package com.kmj.vea.engine

/**
 * One invocation of a native BlockMatrix32 block kernel.
 *
 * weightStorage uses the native column-major-within-block arrangement:
 * weight[weightElementOffset + column * outputRows + row].
 * outputElementOffset is measured in float32 elements.
 *
 * These arrays are owned by the BlockMatrix invocation. Kernels must treat
 * weightStorage and input as read-only and write their result into output.
 */
data class S5ApiBlockMatrixFloat32Invocation(
    val weightStorage: FloatArray,
    val weightElementOffset: Int,
    val input: FloatArray,
    val output: FloatArray,
    val outputElementOffset: Int,
    val inputFeatures: Int,
    val outputRows: Int
)

/** The exact native pointer-call boundary for one float32 row block. */
fun interface S5ApiBlockMatrixFloat32Kernel {
    fun execute(invocation: S5ApiBlockMatrixFloat32Invocation)
}

/**
 * Context-selected kernels for BlockMatrix32. Full 96-row blocks and a
 * 96-row final block share one native function pointer. The 32/64-row tail
 * kernels are separate function pointers.
 */
data class S5ApiBlockMatrixFloat32KernelSet(
    val rows96: S5ApiBlockMatrixFloat32Kernel,
    val tail32: S5ApiBlockMatrixFloat32Kernel,
    val tail64: S5ApiBlockMatrixFloat32Kernel
) {
    internal fun forRows(rows: Int): S5ApiBlockMatrixFloat32Kernel = when (rows) {
        32 -> tail32
        64 -> tail64
        96 -> rows96
        else -> throw IllegalArgumentException("Native BlockMatrix32 block width must be 32, 64 or 96.")
    }
}

/** Kernel pointer sets corresponding to one native BlockMatrix32 vtable method. */
class S5ApiBlockMatrix32KernelContext(
    val vtable28: S5ApiBlockMatrixFloat32KernelSet,
    val vtable30: S5ApiBlockMatrixFloat32KernelSet
) {
    internal fun forVtable(slot: S5ApiBlockMatrixVtableSlot): S5ApiBlockMatrixFloat32KernelSet =
        when (slot) {
            S5ApiBlockMatrixVtableSlot.OFFSET_28 -> vtable28
            S5ApiBlockMatrixVtableSlot.OFFSET_30 -> vtable30
        }
}

/** One invocation of a native BlockMatrix16 kernel; output remains float32. */
data class S5ApiBlockMatrixFloat16Invocation(
    val weightStorage: ShortArray,
    val weightElementOffset: Int,
    val input: FloatArray,
    val output: FloatArray,
    val outputElementOffset: Int,
    val inputFeatures: Int,
    val outputRows: Int
)

/** The exact native pointer-call boundary for one 16-bit-weight row block. */
fun interface S5ApiBlockMatrixFloat16Kernel {
    fun execute(invocation: S5ApiBlockMatrixFloat16Invocation)
}

data class S5ApiBlockMatrixFloat16KernelSet(
    val rows96: S5ApiBlockMatrixFloat16Kernel,
    val tail32: S5ApiBlockMatrixFloat16Kernel,
    val tail64: S5ApiBlockMatrixFloat16Kernel
) {
    internal fun forRows(rows: Int): S5ApiBlockMatrixFloat16Kernel = when (rows) {
        32 -> tail32
        64 -> tail64
        96 -> rows96
        else -> throw IllegalArgumentException("Native BlockMatrix16 block width must be 32, 64 or 96.")
    }
}

/** Kernel pointer sets corresponding to one native BlockMatrix16 vtable method. */
class S5ApiBlockMatrix16KernelContext(
    val vtable28: S5ApiBlockMatrixFloat16KernelSet,
    val vtable30: S5ApiBlockMatrixFloat16KernelSet
) {
    internal fun forVtable(slot: S5ApiBlockMatrixVtableSlot): S5ApiBlockMatrixFloat16KernelSet =
        when (slot) {
            S5ApiBlockMatrixVtableSlot.OFFSET_28 -> vtable28
            S5ApiBlockMatrixVtableSlot.OFFSET_30 -> vtable30
        }
}

/** Native virtual method selector used by the BlockMatrix subclasses. */
enum class S5ApiBlockMatrixVtableSlot(val byteOffset: Int) {
    OFFSET_28(0x28),
    OFFSET_30(0x30)
}

/**
 * Shared block iteration used by the two native BlockMatrix storage widths.
 *
 * FUN_180071f90 / FUN_180072870 and FUN_180071ac0 / FUN_1800723b0 all:
 * - execute every block except the last with the row-96 kernel;
 * - execute the last block with a 32- or 64-row specialization, or reuse
 *   the row-96 kernel for a full final block;
 * - advance the matrix pointer by columnCount * 96 elements per block;
 * - advance the output pointer by 96 float elements per block.
 *
 * The actual DSP math remains in the injected kernels. This dispatcher only
 * reproduces the native block selection and pointer-offset contract.
 */
internal object S5ApiBlockMatrixBlockDispatcher {
    fun dispatchFloat32(
        layout: S5ApiBlockMatrixLayout,
        weightStorage: FloatArray,
        input: FloatArray,
        output: FloatArray,
        kernels: S5ApiBlockMatrixFloat32KernelSet
    ) {
        validateBuffers(layout, input, output, weightStorage.size)
        for (blockIndex in 0 until layout.blockCount - 1) {
            kernels.rows96.execute(
                S5ApiBlockMatrixFloat32Invocation(
                    weightStorage = weightStorage,
                    weightElementOffset = checkedWeightOffset(layout, blockIndex),
                    input = input,
                    output = output,
                    outputElementOffset = blockIndex * S5ApiBlockMatrixLayout.ROWS_PER_BLOCK,
                    inputFeatures = layout.columnCount,
                    outputRows = S5ApiBlockMatrixLayout.ROWS_PER_BLOCK
                )
            )
        }

        val lastBlockIndex = layout.blockCount - 1
        kernels.forRows(layout.lastBlockWidth).execute(
            S5ApiBlockMatrixFloat32Invocation(
                weightStorage = weightStorage,
                weightElementOffset = checkedWeightOffset(layout, lastBlockIndex),
                input = input,
                output = output,
                outputElementOffset = layout.lastBlockBaseRow,
                inputFeatures = layout.columnCount,
                outputRows = layout.lastBlockWidth
            )
        )
        require(output.all { it.isFinite() }) {
            "BlockMatrix32 kernel dispatch produced a non-finite output."
        }
    }

    fun dispatchFloat16(
        layout: S5ApiBlockMatrixLayout,
        weightStorage: ShortArray,
        input: FloatArray,
        output: FloatArray,
        kernels: S5ApiBlockMatrixFloat16KernelSet
    ) {
        validateBuffers(layout, input, output, weightStorage.size)
        for (blockIndex in 0 until layout.blockCount - 1) {
            kernels.rows96.execute(
                S5ApiBlockMatrixFloat16Invocation(
                    weightStorage = weightStorage,
                    weightElementOffset = checkedWeightOffset(layout, blockIndex),
                    input = input,
                    output = output,
                    outputElementOffset = blockIndex * S5ApiBlockMatrixLayout.ROWS_PER_BLOCK,
                    inputFeatures = layout.columnCount,
                    outputRows = S5ApiBlockMatrixLayout.ROWS_PER_BLOCK
                )
            )
        }

        val lastBlockIndex = layout.blockCount - 1
        kernels.forRows(layout.lastBlockWidth).execute(
            S5ApiBlockMatrixFloat16Invocation(
                weightStorage = weightStorage,
                weightElementOffset = checkedWeightOffset(layout, lastBlockIndex),
                input = input,
                output = output,
                outputElementOffset = layout.lastBlockBaseRow,
                inputFeatures = layout.columnCount,
                outputRows = layout.lastBlockWidth
            )
        )
        require(output.all { it.isFinite() }) {
            "BlockMatrix16 kernel dispatch produced a non-finite output."
        }
    }

    private fun validateBuffers(
        layout: S5ApiBlockMatrixLayout,
        input: FloatArray,
        output: FloatArray,
        weightCount: Int
    ) {
        require(input.size == layout.columnCount) {
            "BlockMatrix input must contain exactly ${layout.columnCount} float values."
        }
        val paddedOutputRows = layout.lastBlockBaseRow + layout.lastBlockWidth
        require(output.size >= paddedOutputRows) {
            "BlockMatrix output must contain the padded row extent of $paddedOutputRows float values."
        }
        require(weightCount == layout.allocatedElements) {
            "BlockMatrix backing storage does not match its allocated geometry."
        }
        require(input.all { it.isFinite() }) {
            "BlockMatrix input contains a non-finite value."
        }
        require(output.all { it.isFinite() }) {
            "BlockMatrix output contains a non-finite value."
        }
    }

    private fun checkedWeightOffset(
        layout: S5ApiBlockMatrixLayout,
        blockIndex: Int
    ): Int {
        val offset = blockIndex.toLong() *
            layout.columnCount.toLong() *
            S5ApiBlockMatrixLayout.ROWS_PER_BLOCK.toLong()
        require(offset >= 0L && offset + layout.lastBlockWidth.toLong() *
            layout.columnCount.toLong() <= layout.allocatedElements.toLong()) {
            "BlockMatrix block offset exceeds its backing storage."
        }
        return offset.toInt()
    }
}
