package com.kmj.vea.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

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
         * Native type-3 binary property tags found in S5API.dll .rdata.
         * The four-byte prefix is followed by packed row/column/matrix values.
         */
        private val TYPE3_FLOAT32_TAG = byteArrayOf(0x2a, 0x46, 0x33, 0x32) // *F32
        private val TYPE3_FLOAT16_TAG = byteArrayOf(0x2a, 0x46, 0x31, 0x36) // *F16

        /**
         * Parses the native type-3 packed numeric property used by
         * FUN_18001e360. Source ordering is [row][column][matrix], and
         * destination bank pointers are visited in reverse order.
         *
         * *F32 stores raw float32 values and calls vtable +0x20. In a
         * BlockMatrix32 this is a direct float setter; in a BlockMatrix16 it
         * is the context-mapped float-to-16 setter, hence [float16Encoder]
         * is required for that storage mode.
         *
         * *F16 stores raw 16-bit values and calls vtable +0x18. The recovered
         * compatible destination is BlockMatrix16, whose +0x18 method writes
         * raw 16-bit bits. F16-to-BlockMatrix32 is rejected because the
         * observed +0x18 BlockMatrix32 method is a mapped float setter, not
         * this raw-short storage operation.
         */
        fun fromNativeType3PackedProperty(
            encodedProperty: ByteArray,
            rowCount: Int,
            columnCount: Int,
            matrixCount: Int,
            storagePrecision: S5ApiBlockMatrixStoragePrecision,
            float16Encoder: S5ApiBlockMatrixFloat16Encoder? = null
        ): S5ApiBlockMatrixBank {
            require(rowCount > 0 && columnCount > 0 && matrixCount > 0) {
                "Native BlockMatrix bank dimensions must be positive."
            }
            val valueCount = rowCount.toLong() * columnCount.toLong() * matrixCount.toLong()
            require(valueCount <= Int.MAX_VALUE.toLong()) {
                "Native BlockMatrix numeric property exceeds the supported array limit."
            }
            require(encodedProperty.size >= 4) {
                "Native type-3 property is missing its four-byte numeric format tag."
            }

            val isFloat32 = encodedProperty.copyOfRange(0, 4).contentEquals(TYPE3_FLOAT32_TAG)
            val isFloat16 = encodedProperty.copyOfRange(0, 4).contentEquals(TYPE3_FLOAT16_TAG)
            require(isFloat32 || isFloat16) {
                "Native type-3 property tag must be *F32 or *F16."
            }

            return when {
                isFloat32 && storagePrecision == S5ApiBlockMatrixStoragePrecision.FLOAT32 -> {
                    val payloadBytes = valueCount * Float.SIZE_BYTES.toLong()
                    require(payloadBytes == (encodedProperty.size - 4).toLong()) {
                        "Native *F32 payload length does not match rowCount * columnCount * matrixCount."
                    }
                    val payload = ByteBuffer.wrap(encodedProperty, 4, payloadBytes.toInt())
                        .slice()
                        .order(ByteOrder.LITTLE_ENDIAN)
                    val matrices = List(matrixCount) { S5ApiBlockMatrix32(rowCount, columnCount) }
                    fillReverseBankOrder(rowCount, columnCount, matrixCount) { row, column, sourceBank ->
                        val sourceIndex = sourceOffset(row, column, sourceBank, columnCount, matrixCount)
                        val value = payload.getFloat(sourceIndex * Float.SIZE_BYTES)
                        require(value.isFinite()) {
                            "Native *F32 payload contains a non-finite value."
                        }
                        matrices[matrixCount - sourceBank - 1].setValue(row, column, value)
                    }
                    S5ApiBlockMatrixBank(rowCount, columnCount, matrixCount, matrices, null)
                }

                isFloat32 && storagePrecision == S5ApiBlockMatrixStoragePrecision.FLOAT16 -> {
                    val encoder = requireNotNull(float16Encoder) {
                        "Native *F32 to BlockMatrix16 requires the context's float16 conversion callback."
                    }
                    val payloadBytes = valueCount * Float.SIZE_BYTES.toLong()
                    require(payloadBytes == (encodedProperty.size - 4).toLong()) {
                        "Native *F32 payload length does not match rowCount * columnCount * matrixCount."
                    }
                    val payload = ByteBuffer.wrap(encodedProperty, 4, payloadBytes.toInt())
                        .slice()
                        .order(ByteOrder.LITTLE_ENDIAN)
                    val matrices = List(matrixCount) { S5ApiBlockMatrix16(rowCount, columnCount) }
                    fillReverseBankOrder(rowCount, columnCount, matrixCount) { row, column, sourceBank ->
                        val sourceIndex = sourceOffset(row, column, sourceBank, columnCount, matrixCount)
                        val value = payload.getFloat(sourceIndex * Float.SIZE_BYTES)
                        require(value.isFinite()) {
                            "Native *F32 payload contains a non-finite value."
                        }
                        matrices[matrixCount - sourceBank - 1].setMappedValue(
                            rowIndex = row,
                            columnIndex = column,
                            value = value,
                            encoder = encoder
                        )
                    }
                    S5ApiBlockMatrixBank(rowCount, columnCount, matrixCount, null, matrices)
                }

                isFloat16 && storagePrecision == S5ApiBlockMatrixStoragePrecision.FLOAT16 -> {
                    val payloadBytes = valueCount * Short.SIZE_BYTES.toLong()
                    require(payloadBytes == (encodedProperty.size - 4).toLong()) {
                        "Native *F16 payload length does not match rowCount * columnCount * matrixCount."
                    }
                    val payload = ByteBuffer.wrap(encodedProperty, 4, payloadBytes.toInt())
                        .slice()
                        .order(ByteOrder.LITTLE_ENDIAN)
                    val matrices = List(matrixCount) { S5ApiBlockMatrix16(rowCount, columnCount) }
                    fillReverseBankOrder(rowCount, columnCount, matrixCount) { row, column, sourceBank ->
                        val sourceIndex = sourceOffset(row, column, sourceBank, columnCount, matrixCount)
                        val bits = payload.getShort(sourceIndex * Short.SIZE_BYTES)
                        matrices[matrixCount - sourceBank - 1].setRawBits(row, column, bits)
                    }
                    S5ApiBlockMatrixBank(rowCount, columnCount, matrixCount, null, matrices)
                }

                else -> throw IllegalArgumentException(
                    "Native *F16 source values require BlockMatrix16 storage."
                )
            }
        }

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
