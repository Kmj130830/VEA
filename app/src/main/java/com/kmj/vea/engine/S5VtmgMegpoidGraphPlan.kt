package com.kmj.vea.engine

/**
 * Explicit operator selection for the three recovered renderer projection
 * primitives. Selecting an operator does not bind a VTMG layer to a renderer
 * stage; that descriptor mapping remains a separate reverse-engineering task.
 */
enum class S5VtmgProjectionOperator {
    STRIDE2_CONV1D_C5440,
    BANKED_LINEAR_C6390,
    UPSAMPLE_2X_C72D0
}

/** One prepared VTMG weight set for the native banked-linear primitive. */
class S5VtmgBankedProjectionPlan(
    val layerName: String,
    weights: FloatArray,
    bias: FloatArray,
    val inputFeatures: Int,
    val outputFeatures: Int,
    val banks: Int
) {
    private val weightValues = weights.copyOf()
    private val biasValues = bias.copyOf()

    val weights: FloatArray get() = weightValues.copyOf()
    val bias: FloatArray get() = biasValues.copyOf()
    val weightRowStride: Int get() = inputFeatures
    val weightBankStride: Int get() = outputFeatures * inputFeatures

    init {
        require(layerName.isNotBlank())
        require(inputFeatures > 0 && outputFeatures > 0 && banks > 0)
        val bankStride = outputFeatures.toLong() * inputFeatures.toLong()
        require(bankStride <= Int.MAX_VALUE.toLong())
        require(bankStride * banks.toLong() == weightValues.size.toLong()) {
            "VTMG layer '" + layerName + "' has an invalid converted bank-weight length."
        }
        require(biasValues.size == outputFeatures)
        require(weightValues.all { it.isFinite() } && biasValues.all { it.isFinite() })
    }

    fun project(
        input: FloatArray,
        positions: Int,
        execute: (
            FloatArray, Int, Int, FloatArray, FloatArray, Int, Int, Int, Int
        ) -> FloatArray = { w, rowStride, bankStride, x, b, inCount, outCount, frames, bankCount ->
            NativeS5TensorBridge.applyBankedLinearProjection(
                weights = w,
                weightRowStride = rowStride,
                weightBankStride = bankStride,
                input = x,
                bias = b,
                inputFeatures = inCount,
                outputFeatures = outCount,
                positions = frames,
                banks = bankCount
            )
        }
    ): FloatArray {
        require(positions > 0)
        val inputCount = inputFeatures.toLong() * positions.toLong()
        require(inputCount == input.size.toLong()) {
            "VTMG layer '" + layerName + "' expects [inputFeature][position] input."
        }
        require(input.all { it.isFinite() })
        val outputCount = outputFeatures.toLong() * positions.toLong() * banks.toLong()
        require(outputCount in 1..Int.MAX_VALUE.toLong())
        val output = execute(
            weightValues, weightRowStride, weightBankStride, input, biasValues,
            inputFeatures, outputFeatures, positions, banks
        )
        require(output.size.toLong() == outputCount) {
            "VTMG layer '" + layerName + "' returned an invalid banked output length."
        }
        require(output.all { it.isFinite() })
        return output
    }
}

/** Operator-ready temporal weights in [output][input][kernelTap] order. */
class S5VtmgTemporalProjectionPlan(
    val layerName: String,
    weights: FloatArray,
    bias: FloatArray,
    val inputChannels: Int,
    val outputChannels: Int,
    val kernelWidth: Int
) {
    private val weightValues = weights.copyOf()
    private val biasValues = bias.copyOf()
    val weights: FloatArray get() = weightValues.copyOf()
    val bias: FloatArray get() = biasValues.copyOf()

    init {
        require(layerName.isNotBlank())
        require(inputChannels > 0 && outputChannels > 0 && kernelWidth > 0)
        require(outputChannels.toLong() * inputChannels * kernelWidth ==
            weightValues.size.toLong())
        require(biasValues.size == outputChannels)
        require(weightValues.all { it.isFinite() } && biasValues.all { it.isFinite() })
    }

    fun projectStride2(
        input: FloatArray,
        positions: Int,
        execute: (FloatArray, FloatArray, FloatArray?, Int, Int, Int, Int) -> FloatArray =
            NativeS5TensorBridge::applyStride2Conv1dProjection
    ): FloatArray {
        require(positions > 0)
        require(input.size.toLong() == inputChannels.toLong() * positions)
        require(input.all { it.isFinite() })
        val outputPositions = (positions.toLong() - (kernelWidth.toLong() % 2L)) / 2L + 1L
        val outputCount = outputChannels.toLong() * outputPositions
        require(outputCount in 1..Int.MAX_VALUE.toLong())
        val output = execute(
            input, weightValues, biasValues,
            inputChannels, outputChannels, positions, kernelWidth
        )
        require(output.size.toLong() == outputCount)
        require(output.all { it.isFinite() })
        return output
    }

    fun projectUpsample2(
        input: FloatArray,
        positions: Int,
        execute: (FloatArray, FloatArray, FloatArray?, Int, Int, Int) -> FloatArray =
            NativeS5TensorBridge::applyUpsample2Conv3Projection
    ): FloatArray {
        require(kernelWidth == 3) {
            "The recovered C72D0 projection requires a three-tap kernel."
        }
        require(positions > 0)
        require(input.size.toLong() == inputChannels.toLong() * positions)
        require(input.all { it.isFinite() })
        val outputCount = outputChannels.toLong() * positions.toLong() * 2L
        require(outputCount in 1..Int.MAX_VALUE.toLong())
        val output = execute(
            input, weightValues, biasValues, inputChannels, outputChannels, positions
        )
        require(output.size.toLong() == outputCount)
        require(output.all { it.isFinite() })
        return output
    }
}

/** Executor seam keeps plan tests independent of Android JNI. */
interface S5VtmgGraphOperatorExecutor {
    fun projectBanked(
        plan: S5VtmgBankedProjectionPlan,
        input: FloatArray,
        positions: Int
    ): FloatArray

    fun projectStride2(
        plan: S5VtmgTemporalProjectionPlan,
        input: FloatArray,
        positions: Int
    ): FloatArray

    fun projectUpsample2(
        plan: S5VtmgTemporalProjectionPlan,
        input: FloatArray,
        positions: Int
    ): FloatArray
}

object NativeS5VtmgGraphOperatorExecutor : S5VtmgGraphOperatorExecutor {
    override fun projectBanked(
        plan: S5VtmgBankedProjectionPlan, input: FloatArray, positions: Int
    ): FloatArray = plan.project(input, positions)

    override fun projectStride2(
        plan: S5VtmgTemporalProjectionPlan, input: FloatArray, positions: Int
    ): FloatArray = plan.projectStride2(input, positions)

    override fun projectUpsample2(
        plan: S5VtmgTemporalProjectionPlan, input: FloatArray, positions: Int
    ): FloatArray = plan.projectUpsample2(input, positions)
}

/**
 * Both native layouts prepared from one three-bank VTMG convolution layer.
 * This object deliberately leaves stage/descriptor ownership unresolved.
 */
data class S5VtmgRendererProjectionPlan(
    val layerName: String,
    val banked: S5VtmgBankedProjectionPlan,
    val temporal: S5VtmgTemporalProjectionPlan
) {
    init {
        require(layerName.isNotBlank())
        require(banked.banks == 3 && temporal.kernelWidth == 3)
        require(banked.inputFeatures == temporal.inputChannels)
        require(banked.outputFeatures == temporal.outputChannels)
    }

    fun projectWithOperator(
        operator: S5VtmgProjectionOperator,
        input: FloatArray,
        positions: Int,
        executor: S5VtmgGraphOperatorExecutor = NativeS5VtmgGraphOperatorExecutor
    ): FloatArray = when (operator) {
        S5VtmgProjectionOperator.STRIDE2_CONV1D_C5440 ->
            executor.projectStride2(temporal, input, positions)
        S5VtmgProjectionOperator.BANKED_LINEAR_C6390 ->
            executor.projectBanked(banked, input, positions)
        S5VtmgProjectionOperator.UPSAMPLE_2X_C72D0 ->
            executor.projectUpsample2(temporal, input, positions)
    }
}

/** A same-ordinal convN/condN pair; ordinal matching is not stage mapping. */
data class S5VtmgConditionalConvolutionPairPlan(
    val ordinal: Int,
    val convolution: S5VtmgRendererProjectionPlan,
    val conditioning: S5VtmgBankedProjectionPlan
) {
    init {
        require(ordinal in 1..3)
        require(convolution.layerName == "conv" + ordinal)
        require(conditioning.layerName == "cond" + ordinal)
        require(conditioning.inputFeatures == S5VtmgMegpoidGraphPlan.CONDITION_FEATURES)
        require(conditioning.outputFeatures == convolution.banked.outputFeatures)
        require(conditioning.banks == 1)
    }
}

/**
 * Operator-prepared view of the nine named shared VTMG tensors.
 *
 * This plan executes individual projection primitives only. It is not the
 * complete Megpoid forward graph: recurrent/conditioning activation order,
 * descriptor-to-stage binding, spectrum generation, and PCM remain separate.
 */
data class S5VtmgMegpoidGraphPlan(
    val pre1: S5VtmgBankedProjectionPlan,
    val pre2: S5VtmgBankedProjectionPlan,
    val convolutionPairs: List<S5VtmgConditionalConvolutionPairPlan>,
    val linear: S5VtmgBankedProjectionPlan
) {
    init {
        require(pre1.layerName == "pre1" && pre1.inputFeatures == PHONEME_FEATURES &&
            pre1.outputFeatures == HIDDEN_FEATURES && pre1.banks == 1)
        require(pre2.layerName == "pre2" && pre2.inputFeatures == HIDDEN_FEATURES &&
            pre2.outputFeatures == HIDDEN_FEATURES && pre2.banks == 1)
        require(convolutionPairs.map { it.ordinal } == listOf(1, 2, 3))
        require(convolutionPairs.all {
            it.convolution.banked.inputFeatures == HIDDEN_FEATURES &&
                it.convolution.banked.outputFeatures == CONDITIONED_FEATURES
        })
        require(linear.layerName == "linear" && linear.inputFeatures == HIDDEN_FEATURES &&
            linear.outputFeatures == OUTPUT_FEATURES && linear.banks == 1)
    }

    fun projectPre1(
        input: FloatArray,
        positions: Int,
        executor: S5VtmgGraphOperatorExecutor = NativeS5VtmgGraphOperatorExecutor
    ): FloatArray = executor.projectBanked(pre1, input, positions)

    fun projectPre2(
        input: FloatArray,
        positions: Int,
        executor: S5VtmgGraphOperatorExecutor = NativeS5VtmgGraphOperatorExecutor
    ): FloatArray = executor.projectBanked(pre2, input, positions)

    fun projectConditioning(
        ordinal: Int,
        input: FloatArray,
        positions: Int,
        executor: S5VtmgGraphOperatorExecutor = NativeS5VtmgGraphOperatorExecutor
    ): FloatArray = executor.projectBanked(requirePair(ordinal).conditioning, input, positions)

    fun projectConvolution(
        ordinal: Int,
        operator: S5VtmgProjectionOperator,
        input: FloatArray,
        positions: Int,
        executor: S5VtmgGraphOperatorExecutor = NativeS5VtmgGraphOperatorExecutor
    ): FloatArray = requirePair(ordinal).convolution.projectWithOperator(
        operator, input, positions, executor
    )

    fun projectLinear(
        input: FloatArray,
        positions: Int,
        executor: S5VtmgGraphOperatorExecutor = NativeS5VtmgGraphOperatorExecutor
    ): FloatArray = executor.projectBanked(linear, input, positions)

    fun requirePair(ordinal: Int): S5VtmgConditionalConvolutionPairPlan =
        convolutionPairs.singleOrNull { it.ordinal == ordinal }
            ?: throw IllegalArgumentException("No VTMG conv/cond pair with ordinal " + ordinal + ".")

    val layerNames: Set<String>
        get() = buildSet {
            add(pre1.layerName)
            add(pre2.layerName)
            convolutionPairs.forEach {
                add(it.convolution.layerName)
                add(it.conditioning.layerName)
            }
            add(linear.layerName)
        }

    companion object {
        const val PHONEME_FEATURES = 82
        const val HIDDEN_FEATURES = 32
        const val CONDITION_FEATURES = 26
        const val CONDITIONED_FEATURES = 64
        const val OUTPUT_FEATURES = 3
    }
}

/**
 * Transposes the current row/column/matrix VTMG representation through the
 * already recovered aligned bank storage. It does not depend on the older
 * S5VtmgPackedGraphLayerWeights model used by the main branch.
 */
private fun S5VtmgGraphLayerWeights.toPackedBankStorage(): Pair<FloatArray, Int> {
    val matrices = materializeWeightMatrices()
    require(matrices.size == spec.weightMatrixCount)
    val stride = matrices.first().rowStrideElements
    require(matrices.all {
        it.rowCount == spec.weightRowCount &&
            it.columnCount == spec.weightColumnCount &&
            it.rowStrideElements == stride
    })
    val matrixSize = stride.toLong() * spec.weightColumnCount.toLong()
    val totalSize = matrixSize * matrices.size.toLong()
    require(totalSize in 1..Int.MAX_VALUE.toLong())
    val packed = FloatArray(totalSize.toInt())
    matrices.forEachIndexed { bank, matrix ->
        matrix.copyStorage().copyInto(packed, destinationOffset = bank * matrixSize.toInt())
    }
    return packed to stride
}

fun S5VtmgGraphLayerWeights.toBankedProjectionPlan(
    convert: (FloatArray, Int, Int, Int, Int) -> FloatArray =
        NativeS5TensorBridge::convertVtmgBankWeightsForV0Naive
): S5VtmgBankedProjectionPlan {
    val (packed, paddedOutputFeatures) = toPackedBankStorage()
    val converted = convert(
        packed,
        spec.weightRowCount,
        spec.weightColumnCount,
        paddedOutputFeatures,
        spec.weightMatrixCount
    )
    val expected = spec.weightRowCount.toLong() *
        spec.weightColumnCount.toLong() * spec.weightMatrixCount.toLong()
    require(converted.size.toLong() == expected)
    require(converted.all { it.isFinite() })
    return S5VtmgBankedProjectionPlan(
        layerName = layerName,
        weights = converted,
        bias = bias,
        inputFeatures = spec.weightColumnCount,
        outputFeatures = spec.weightRowCount,
        banks = spec.weightMatrixCount
    )
}

fun S5VtmgGraphLayerWeights.toTemporalProjectionPlan(
    kernelWidth: Int = spec.weightMatrixCount
): S5VtmgTemporalProjectionPlan {
    require(kernelWidth == spec.weightMatrixCount && kernelWidth > 0)
    val matrices = materializeWeightMatrices()
    val expected = spec.weightRowCount.toLong() *
        spec.weightColumnCount.toLong() * kernelWidth.toLong()
    require(expected <= Int.MAX_VALUE.toLong())
    val temporalWeights = FloatArray(expected.toInt())
    for (output in 0 until spec.weightRowCount) {
        for (input in 0 until spec.weightColumnCount) {
            for (tap in 0 until kernelWidth) {
                val target = (output * spec.weightColumnCount + input) * kernelWidth + tap
                temporalWeights[target] = matrices[tap].valueAt(output, input)
            }
        }
    }
    return S5VtmgTemporalProjectionPlan(
        layerName = layerName,
        weights = temporalWeights,
        bias = bias,
        inputChannels = spec.weightColumnCount,
        outputChannels = spec.weightRowCount,
        kernelWidth = kernelWidth
    )
}

fun S5VtmgGraphLayerWeights.toRendererProjectionPlan(
    convertBanked: (FloatArray, Int, Int, Int, Int) -> FloatArray =
        NativeS5TensorBridge::convertVtmgBankWeightsForV0Naive
): S5VtmgRendererProjectionPlan {
    require(spec.weightMatrixCount == 3)
    return S5VtmgRendererProjectionPlan(
        layerName = layerName,
        banked = toBankedProjectionPlan(convertBanked),
        temporal = toTemporalProjectionPlan(kernelWidth = 3)
    )
}

/** Builds operator-ready projections from the currently decoded VTMG graph. */
object S5VtmgMegpoidGraphPlanBuilder {
    fun build(
        graph: S5VtmgBaseGraphWeights,
        convertBanked: (FloatArray, Int, Int, Int, Int) -> FloatArray =
            NativeS5TensorBridge::convertVtmgBankWeightsForV0Naive
    ): S5VtmgMegpoidGraphPlan {
        val expected = S5VtmgGraphTensorCatalog.layers.associateBy { it.layerName }
        val actualNames = graph.layers.map { it.layerName }
        require(actualNames.size == expected.size && actualNames.toSet() == expected.keys) {
            "The decoded VTMG graph must contain exactly one of each of the nine expected layers."
        }
        graph.layers.forEach { layer ->
            require(layer.spec == expected.getValue(layer.layerName)) {
                "VTMG layer '" + layer.layerName + "' does not match the recovered tensor geometry."
            }
        }

        val byName = graph.layers.associateBy { it.layerName }
        val pairs = (1..3).map { ordinal ->
            S5VtmgConditionalConvolutionPairPlan(
                ordinal = ordinal,
                convolution = byName.getValue("conv" + ordinal)
                    .toRendererProjectionPlan(convertBanked),
                conditioning = byName.getValue("cond" + ordinal)
                    .toBankedProjectionPlan(convertBanked)
            )
        }
        return S5VtmgMegpoidGraphPlan(
            pre1 = byName.getValue("pre1").toBankedProjectionPlan(convertBanked),
            pre2 = byName.getValue("pre2").toBankedProjectionPlan(convertBanked),
            convolutionPairs = pairs,
            linear = byName.getValue("linear").toBankedProjectionPlan(convertBanked)
        )
    }

    /**
     * Builds the plan directly from the named-layer index already owned by
     * S5VoicebankModelPackage. This avoids reparsing VOCALOID7.vtmg through a
     * second container path and verifies every decoded descriptor shape
     * against the shared graph catalog before preparing projection layouts.
     */
    fun build(
        index: S5MegpoidNamedLayerTensorIndex,
        tensorDecoder: S5TypedTensorDecoder = NativeS5TypedTensorDecoder,
        convertBanked: (FloatArray, Int, Int, Int, Int) -> FloatArray =
            NativeS5TensorBridge::convertVtmgBankWeightsForV0Naive
    ): S5VtmgMegpoidGraphPlan {
        val graph = S5VtmgBaseGraphWeights(
            S5VtmgGraphTensorCatalog.layers.map { spec ->
                val layerId = S5MegpoidNamedLayer.entries.singleOrNull {
                    it.modelName == spec.layerName
                } ?: throw IllegalArgumentException(
                    "VTMG graph catalog layer '" + spec.layerName +
                        "' has no named-layer index entry."
                )
                val parameters = index.requireLayer(layerId)
                val shape = parameters.shapeOrNull()
                    ?: throw IllegalArgumentException(
                        "Named VTMG layer '" + spec.layerName +
                            "' has inconsistent weight/bias dimensions."
                    )
                require(shape.axis0Count == spec.weightRowCount &&
                    shape.axis1Count == spec.weightColumnCount &&
                    shape.matrixCount == spec.weightMatrixCount &&
                    shape.biasElementCount == spec.biasElementCount) {
                    "Named VTMG layer '" + spec.layerName +
                        "' does not match the recovered graph tensor catalog."
                }
                S5VtmgGraphLayerWeights(
                    spec = spec,
                    weight = parameters.weight.decodeFloatArray(tensorDecoder),
                    bias = parameters.bias.decodeFloatArray(tensorDecoder)
                )
            }
        )
        return build(graph, convertBanked)
    }
}
