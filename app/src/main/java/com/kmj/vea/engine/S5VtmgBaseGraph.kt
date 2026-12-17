package com.kmj.vea.engine

/**
 * Matrix geometry recovered from FUN_180068190 calls to FUN_180064670.
 * Source values are interleaved [row][column][matrix]. Each matrix has
 * weightRowCount output rows and weightColumnCount input columns.
 */
data class S5VtmgGraphTensorSpec(
    val layerName: String,
    val weightRowCount: Int,
    val weightColumnCount: Int,
    val weightMatrixCount: Int = 1,
    val biasElementCount: Int = weightRowCount
) {
    init {
        require(layerName.isNotBlank())
        require(weightRowCount > 0 && weightColumnCount > 0 && weightMatrixCount > 0)
        require(biasElementCount == weightRowCount)
        require(weightElementCountLong <= Int.MAX_VALUE.toLong())
    }

    val weightElementCount: Int
        get() = weightElementCountLong.toInt()

    private val weightElementCountLong: Long
        get() = weightRowCount.toLong() * weightColumnCount.toLong() *
            weightMatrixCount.toLong()

    val weightKey: String
        get() = S5ModelTensorKey.derive(layerName, S5ModelTensorKey.Member.WEIGHT)

    val biasKey: String
        get() = S5ModelTensorKey.derive(layerName, S5ModelTensorKey.Member.BIAS)

    /** Native source offset for [row][column][matrix] interleaving. */
    fun sourceElementOffset(row: Int, column: Int, matrix: Int): Int {
        require(row in 0 until weightRowCount)
        require(column in 0 until weightColumnCount)
        require(matrix in 0 until weightMatrixCount)
        val offset = (row.toLong() * weightColumnCount.toLong() + column.toLong()) *
            weightMatrixCount.toLong() + matrix.toLong()
        require(offset in 0 until weightElementCountLong)
        return offset.toInt()
    }
}

/**
 * Compact matrix created by FUN_180064670 before it is attached to the later
 * operator object. Rows are contiguous within each column; each column starts
 * at rowStrideElements = alignUp(rowCount, 8).
 *
 * This is not S5ApiBlockMatrix32, whose backing storage uses 96-row blocks.
 */
class S5VtmgColumnMajorMatrix(
    val rowCount: Int,
    val columnCount: Int,
    val rowStrideElements: Int,
    storage: FloatArray
) {
    private val values = storage.copyOf()

    init {
        require(rowCount > 0 && columnCount > 0)
        require(rowStrideElements >= rowCount &&
            rowStrideElements % NATIVE_ROW_ALIGNMENT == 0)
        val expected = rowStrideElements.toLong() * columnCount.toLong()
        require(expected == values.size.toLong())
        require(values.all { it.isFinite() })
    }

    fun valueAt(row: Int, column: Int): Float {
        require(row in 0 until rowCount && column in 0 until columnCount)
        return values[column * rowStrideElements + row]
    }

    /**
     * Copies the logical [output-row][input-column] matrix into contiguous
     * row-major storage for the portable SGEMM kernel. Native column padding
     * is omitted; no weights are transposed or otherwise modified.
     */
    fun copyRowMajorValues(): FloatArray {
        val result = FloatArray(rowCount * columnCount)
        for (row in 0 until rowCount) {
            for (column in 0 until columnCount) {
                result[row * columnCount + column] = valueAt(row, column)
            }
        }
        return result
    }

    fun copyStorage(): FloatArray = values.copyOf()

    companion object {
        const val NATIVE_ROW_ALIGNMENT = 8

        fun alignedRowStride(rowCount: Int): Int {
            require(rowCount > 0)
            val stride = ((rowCount.toLong() + 7L) / 8L) * 8L
            require(stride <= Int.MAX_VALUE.toLong())
            return stride.toInt()
        }

        /**
         * Splits one native [row][column][matrix] source vector into a single
         * matrix using the column-major padded destination layout.
         */
        fun fromInterleavedTensor(
            spec: S5VtmgGraphTensorSpec,
            source: FloatArray,
            matrixIndex: Int
        ): S5VtmgColumnMajorMatrix {
            require(source.size == spec.weightElementCount) {
                "VTMG " + spec.layerName + " source has " + source.size +
                    " values; expected " + spec.weightElementCount + "."
            }
            require(source.all { it.isFinite() }) {
                "VTMG " + spec.layerName + " source contains a non-finite value."
            }
            require(matrixIndex in 0 until spec.weightMatrixCount)
            val stride = alignedRowStride(spec.weightRowCount)
            val storageCount = stride.toLong() * spec.weightColumnCount.toLong()
            require(storageCount <= Int.MAX_VALUE.toLong())
            val storage = FloatArray(storageCount.toInt())
            for (row in 0 until spec.weightRowCount) {
                for (column in 0 until spec.weightColumnCount) {
                    storage[column * stride + row] =
                        source[spec.sourceElementOffset(row, column, matrixIndex)]
                }
            }
            return S5VtmgColumnMajorMatrix(
                rowCount = spec.weightRowCount,
                columnCount = spec.weightColumnCount,
                rowStrideElements = stride,
                storage = storage
            )
        }

        /** Creates the one-column, eight-row-aligned bias matrix. */
        fun fromBiasVector(bias: FloatArray): S5VtmgColumnMajorMatrix {
            require(bias.isNotEmpty() && bias.all { it.isFinite() })
            val stride = alignedRowStride(bias.size)
            val storage = FloatArray(stride)
            bias.copyInto(storage)
            return S5VtmgColumnMajorMatrix(
                rowCount = bias.size,
                columnCount = 1,
                rowStrideElements = stride,
                storage = storage
            )
        }
    }
}

class S5VtmgGraphLayerWeights(
    val spec: S5VtmgGraphTensorSpec,
    weight: FloatArray,
    bias: FloatArray
) {
    private val weightValues = weight.copyOf()
    private val biasValues = bias.copyOf()

    val layerName: String
        get() = spec.layerName

    val weight: FloatArray
        get() = weightValues.copyOf()

    val bias: FloatArray
        get() = biasValues.copyOf()

    init {
        require(weightValues.size == spec.weightElementCount) {
            "VTMG " + spec.layerName + " weight has " + weightValues.size +
                " values; expected " + spec.weightElementCount + "."
        }
        require(biasValues.size == spec.biasElementCount) {
            "VTMG " + spec.layerName + " bias has " + biasValues.size +
                " values; expected " + spec.biasElementCount + "."
        }
        require(weightValues.all { it.isFinite() } && biasValues.all { it.isFinite() })
    }

    val weightMatrixCount: Int
        get() = spec.weightMatrixCount

    fun materializeWeightMatrix(matrixIndex: Int): S5VtmgColumnMajorMatrix =
        S5VtmgColumnMajorMatrix.fromInterleavedTensor(
            spec = spec,
            source = weightValues,
            matrixIndex = matrixIndex
        )

    fun materializeWeightMatrices(): List<S5VtmgColumnMajorMatrix> =
        List(spec.weightMatrixCount) { index -> materializeWeightMatrix(index) }

    fun materializeBiasMatrix(): S5VtmgColumnMajorMatrix =
        S5VtmgColumnMajorMatrix.fromBiasVector(biasValues)
}

data class S5VtmgBaseGraphWeights(
    val layers: List<S5VtmgGraphLayerWeights>
) {
    val totalFloatCount: Long
        get() = layers.sumOf {
            it.spec.weightElementCount.toLong() + it.spec.biasElementCount.toLong()
        }

    fun requireLayer(name: String): S5VtmgGraphLayerWeights =
        layers.singleOrNull { it.layerName == name }
            ?: throw IllegalArgumentException("VTMG base graph has no layer '" + name + "'.")
}

/**
 * Catalog for the shared V7 base graph in VOCALOID7.vtmg.
 *
 * FUN_180068190 loads these shapes through FUN_180064670. Native dimensions
 * are output rows x input columns. Conv matrix planes are the innermost
 * source axis and are separated into independent matrices by the native
 * loader.
 */
object S5VtmgGraphTensorCatalog {
    const val BASE_GRAPH_OBJECT_KEY = "6957915c8dfb4d554a8df92ee40e523d"

    val layers: List<S5VtmgGraphTensorSpec> = listOf(
        S5VtmgGraphTensorSpec("pre1", 32, 82),
        S5VtmgGraphTensorSpec("pre2", 32, 32),
        S5VtmgGraphTensorSpec("conv1", 64, 32, weightMatrixCount = 3),
        S5VtmgGraphTensorSpec("cond1", 64, 26),
        S5VtmgGraphTensorSpec("conv2", 64, 32, weightMatrixCount = 3),
        S5VtmgGraphTensorSpec("cond2", 64, 26),
        S5VtmgGraphTensorSpec("conv3", 64, 32, weightMatrixCount = 3),
        S5VtmgGraphTensorSpec("cond3", 64, 26),
        S5VtmgGraphTensorSpec("linear", 3, 32)
    )

    val expectedTensorKeys: Set<String>
        get() = layers.flatMap { listOf(it.weightKey, it.biasKey) }.toSet()

    fun decode(
        scan: S5ModelJsonScanResult,
        decodeFloatArray: (String) -> FloatArray,
        decodeInt32Array: (String) -> IntArray = {
            throw IllegalArgumentException("The VTMG base graph contains no integer tensor fields.")
        }
    ): S5VtmgBaseGraphWeights {
        require(BASE_GRAPH_OBJECT_KEY in scan.matchedObjectKeys) {
            "VOCALOID7.vtmg does not contain the expected base-graph object."
        }
        val matches = scan.matchedTensorStrings[BASE_GRAPH_OBJECT_KEY]
            ?: throw IllegalArgumentException("The VTMG base-graph object has no typed tensor fields.")
        val actualKeys = matches.map { it.fieldKey }.toSet()
        val missing = expectedTensorKeys - actualKeys
        val unexpected = actualKeys - expectedTensorKeys
        require(missing.isEmpty()) {
            "VTMG base graph is missing expected tensor keys: " +
                missing.sorted().joinToString() + "."
        }
        require(unexpected.isEmpty() && matches.size == expectedTensorKeys.size) {
            "VTMG base graph contains unexpected or duplicate tensor fields."
        }
        require(matches.all { it.typeTag == "*F32" }) {
            "VTMG base graph contains a tensor encoding other than *F32."
        }

        val decoded = S5ModelTensorDecoder.decodeMatches(
            matches = matches,
            decodeFloatArray = decodeFloatArray,
            decodeInt32Array = decodeInt32Array
        ).associateBy { it.fieldKey }

        val result = layers.map { spec ->
            val weight = requireNotNull(decoded[spec.weightKey]) {
                "VTMG layer '" + spec.layerName + "' is missing its weight tensor."
            }
            val bias = requireNotNull(decoded[spec.biasKey]) {
                "VTMG layer '" + spec.layerName + "' is missing its bias tensor."
            }
            require(weight.kind == S5DecodedTensorKind.FLOAT32 &&
                bias.kind == S5DecodedTensorKind.FLOAT32) {
                "VTMG layer '" + spec.layerName + "' must use float32 weights and bias."
            }
            val weightValues = requireNotNull(weight.floatValues)
            val biasValues = requireNotNull(bias.floatValues)
            require(weightValues.size == spec.weightElementCount) {
                "VTMG layer '" + spec.layerName + "' weight has " + weightValues.size +
                    " values; expected " + spec.weightElementCount + "."
            }
            require(biasValues.size == spec.biasElementCount) {
                "VTMG layer '" + spec.layerName + "' bias has " + biasValues.size +
                    " values; expected " + spec.biasElementCount + "."
            }
            S5VtmgGraphLayerWeights(
                spec = spec,
                weight = weightValues,
                bias = biasValues
            )
        }
        return S5VtmgBaseGraphWeights(result)
    }
}

/** Loads the nine shared base-network weight/bias pairs from the installed VTMG. */
object S5VtmgBaseGraphLoader {
    fun load(
        vtmgFile: java.io.File,
        decodeFloatArray: (String) -> FloatArray = NativeS5TensorBridge::decodeTypedFloatArray,
        decodeInt32Array: (String) -> IntArray = NativeS5TensorBridge::decodeTypedInt32Array
    ): S5VtmgBaseGraphWeights {
        val scan = S5ModelContainerScanner.scanContainerFileForObjectKeys(
            containerFile = vtmgFile,
            expectedKind = "VTMG",
            targetObjectKeys = setOf(S5VtmgGraphTensorCatalog.BASE_GRAPH_OBJECT_KEY)
        )
        return S5VtmgGraphTensorCatalog.decode(scan, decodeFloatArray, decodeInt32Array)
    }
}
