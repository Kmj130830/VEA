package com.kmj.vea.engine

/**
 * A collection of BlockMatrix objects constructed from one native numeric
 * property. The native FUN_18001e360 type-4 branch creates param_7 matrices,
 * initializes each with (rowCount=param_6, columnCount=param_5), then fills
 * their cells from one flattened [row][column][matrixIndex] double array.
 *
 * The native setter loop visits destination matrix pointers in reverse order:
 * the first source matrix value is sent to the last destination matrix.
 */
class S5ApiBlockMatrixBank private constructor(
    val rowCount: Int,
    val columnCount: Int,
    val matrixCount: Int,
    private val float32Matrices: List<S5ApiBlockMatrix32>?,
    private val float16Matrices: List<S5ApiBlockMatrix16>?
) {
    val isFloat16: Boolean
        get() = float16Matrices != null

    fun float32Matrix(matrixIndex: Int): S5ApiBlockMatrix32 {
        require(matrixIndex in 0 until matrixCount)
        return requireNotNull(float32Matrices) {
            "This BlockMatrix bank uses 16-bit storage."
        }[matrixIndex]
    }

    fun float16Matrix(matrixIndex: Int): S5ApiBlockMatrix16 {
        require(matrixIndex in 0 until matrixCount)
        return requireNotNull(float16Matrices) {
            "This BlockMatrix bank uses 32-bit storage."
        }[matrixIndex]
    }

    companion object {
        /**
         * Mirrors the native numeric type-4 loader using BlockMatrix32:
         * each source double is cast to float32 and written with +0x20.
         */
        fun fromNativeDoublePropertyFloat32(
            values: DoubleArray,
            rowCount: Int,
            columnCount: Int,
            matrixCount: Int
        ): S5ApiBlockMatrixBank {
            validateGeometry(values.size, rowCount, columnCount, matrixCount)
            require(values.all { it.isFinite() }) {
                "Native numeric property contains a non-finite double."
            }
            val converted = FloatArray(values.size) { index -> values[index].toFloat() }
            require(converted.all { it.isFinite() }) {
                "Native double-to-float32 conversion produced a non-finite value."
            }

            val matrices = List(matrixCount) { S5ApiBlockMatrix32(rowCount, columnCount) }
            fillReverseBankOrder(rowCount, columnCount, matrixCount) { row, column, sourceBank ->
                val sourceOffset = sourceOffset(row, column, sourceBank, columnCount, matrixCount)
                val destinationBank = matrixCount - sourceBank - 1
                matrices[destinationBank].setValue(row, column, converted[sourceOffset])
            }
            return S5ApiBlockMatrixBank(
                rowCount = rowCount,
                columnCount = columnCount,
                matrixCount = matrixCount,
                float32Matrices = matrices,
                float16Matrices = null
            )
        }

        /**
         * Mirrors the native numeric type-4 loader using BlockMatrix16:
         * each source double is cast to float32, then passed to the render
         * context's +0xe8 conversion callback before the raw 16-bit write.
         *
         * The callback is mandatory because the conversion function is a
         * context-owned pointer, not a fixed part of this loader.
         */
        fun fromNativeDoublePropertyFloat16(
            values: DoubleArray,
            rowCount: Int,
            columnCount: Int,
            matrixCount: Int,
            encoder: S5ApiBlockMatrixFloat16Encoder
        ): S5ApiBlockMatrixBank {
            validateGeometry(values.size, rowCount, columnCount, matrixCount)
            require(values.all { it.isFinite() }) {
                "Native numeric property contains a non-finite double."
            }
            val converted = FloatArray(values.size) { index -> values[index].toFloat() }
            require(converted.all { it.isFinite() }) {
                "Native double-to-float32 conversion produced a non-finite value."
            }

            val matrices = List(matrixCount) { S5ApiBlockMatrix16(rowCount, columnCount) }
            fillReverseBankOrder(rowCount, columnCount, matrixCount) { row, column, sourceBank ->
                val sourceOffset = sourceOffset(row, column, sourceBank, columnCount, matrixCount)
                val destinationBank = matrixCount - sourceBank - 1
                matrices[destinationBank].setMappedValue(
                    rowIndex = row,
                    columnIndex = column,
                    value = converted[sourceOffset],
                    encoder = encoder
                )
            }
            return S5ApiBlockMatrixBank(
                rowCount = rowCount,
                columnCount = columnCount,
                matrixCount = matrixCount,
                float32Matrices = null,
                float16Matrices = matrices
            )
        }

        private fun validateGeometry(
            valueCount: Int,
            rowCount: Int,
            columnCount: Int,
            matrixCount: Int
        ) {
            require(rowCount > 0 && columnCount > 0 && matrixCount > 0) {
                "Native BlockMatrix bank dimensions must be positive."
            }
            val expected = rowCount.toLong() * columnCount.toLong() * matrixCount.toLong()
            require(expected <= Int.MAX_VALUE.toLong() && expected == valueCount.toLong()) {
                "Numeric property must contain exactly rowCount * columnCount * matrixCount values."
            }
        }

        private fun sourceOffset(
            row: Int,
            column: Int,
            matrix: Int,
            columnCount: Int,
            matrixCount: Int
        ): Int = ((row.toLong() * columnCount.toLong() + column.toLong()) *
            matrixCount.toLong() + matrix.toLong()).toInt()

        private inline fun fillReverseBankOrder(
            rowCount: Int,
            columnCount: Int,
            matrixCount: Int,
            write: (row: Int, column: Int, sourceBank: Int) -> Unit
        ) {
            for (row in 0 until rowCount) {
                for (column in 0 until columnCount) {
                    // The native source value index advances while the
                    // destination pointer walks from matrixCount-1 down to 0.
                    for (sourceBank in 0 until matrixCount) {
                        write(row, column, sourceBank)
                    }
                }
            }
        }
    }
}
