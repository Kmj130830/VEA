package com.kmj.vea.engine

data class S5MegpoidNativeLayerShape(
    val axis0Count: Int,
    val axis1Count: Int,
    val paddedAxis0Count: Int,
    val matrixCount: Int
)

/**
 * Owner of persistent native BlockMatrix descriptor pairs for the nine
 * VOCALOID7.vtmg layers. Always close this handle when the voicebank is removed.
 */
class S5MegpoidNativeParameterSet internal constructor(
    private var nativeHandle: Long
) : AutoCloseable {
    val isClosed: Boolean
        @Synchronized get() = nativeHandle == 0L

    @Synchronized
    fun layerShape(layer: S5MegpoidNamedLayer): S5MegpoidNativeLayerShape {
        check(nativeHandle != 0L) { "Native Megpoid parameter set is closed." }
        return NativeS5TensorBridge.getNamedLayerParameterShape(nativeHandle, layer.ordinal)
    }

    @Synchronized
    override fun close() {
        val handle = nativeHandle
        nativeHandle = 0L
        NativeS5TensorBridge.destroyNamedLayerParameterSet(handle)
    }
}

data class S5RnnDirectionLayout(
    val layerIndex: Int,
    val directionIndex: Int,
    val inputFeatures: Int,
    val hiddenFeatures: Int,
    val gateFeatures: Int,
    val directionCount: Int,
    val weightIhElements: Long,
    val weightHhElements: Long,
    val biasIhElements: Long,
    val biasHhElements: Long
)

data class S5ContainerHeaderInfo(
    val kind: String,
    val payloadSize: Long,
    val formatWord: Long
) {
    /** Compatibility field used by the editor's original 16-byte prefix scanner. */
    val decodedPayloadSize: Long
        get() = payloadSize
}

/**
 * Native implementation of the recovered S5API tensor and container boundary.
 *
 * This is not a VOCALOID neural renderer. It validates the fixed outer header
 * and packs already-decoded tensor values into the recovered matrix layout.
 */
object NativeS5TensorBridge {
    private val loaded: Boolean = runCatching {
        System.loadLibrary("veas5tensor")
        true
    }.getOrDefault(false)

    val isLoaded: Boolean
        get() = loaded

    val abiVersion: Int
        get() = if (loaded) nativeAbiVersion() else 0

    /**
     * Parses either the editor's historical 16-byte transform prefix or the
     * complete 136-byte S5 package envelope. The 16-byte form preserves the
     * recovered S5API size calculation used by S5ModelJsonScanner:
     * min(totalFileSize, declaredSpan + 8) - 16.
     */
    fun parseContainerHeader(header: ByteArray, totalFileSize: Long): S5ContainerHeaderInfo? {
        if (header.size == 16) {
            require(totalFileSize >= 16L)
            val magic = String(header, 0, 4, Charsets.US_ASCII)
            if (magic !in setOf("VTMB", "VTBR", "VTMG", "VPIT", "VNPV", "VHNV")) {
                return null
            }
            val declaredSpan = readUInt32Le(header, 4)
            val endOffset = declaredSpan + 8L
            val clampedEnd = if (endOffset < 16L || totalFileSize < endOffset) {
                totalFileSize
            } else {
                endOffset
            }
            return S5ContainerHeaderInfo(
                kind = magic,
                payloadSize = clampedEnd - 16L,
                formatWord = readUInt32Le(header, 8)
            )
        }

        check(loaded) { "Native S5 tensor library is not loaded." }
        require(header.size == 136) { "The V7 container header is exactly 136 bytes." }
        require(totalFileSize >= 136L)
        val fields = nativeParseContainerHeader(header, totalFileSize) ?: return null
        if (fields.size != 3) return null
        val kind = when (fields[0].toInt()) {
            1 -> "VTBR"
            2 -> "VPIT"
            3 -> "VHNV"
            4 -> "VTMG"
            else -> return null
        }
        return S5ContainerHeaderInfo(kind, fields[1], fields[2])
    }

    private fun readUInt32Le(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xffL) or
            ((bytes[offset + 1].toLong() and 0xffL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xffL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xffL) shl 24)

    /**
     * Applies the recovered S5API FUN_18002aa90 model-payload preparation step.
     *
     * Known VTBR/VPIT/VHNV/VTMG assets are decoded with the recovered seeded
     * word stream; the native fallback copies unknown 16-byte-or-longer input.
     * This is a container payload transform, not an activation or licensing
     * operation. The decoded bytes are expected to contain a JSON object.
     */
    /** Backwards-compatible name used by the editor's existing container scanner. */
    fun decodeContainerPayload(encodedContainer: ByteArray): ByteArray =
        decodeModelPayload(encodedContainer)

    fun decodeModelPayload(input: ByteArray): ByteArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(input.size <= 128 * 1024 * 1024) {
            "S5 model payload exceeds the 128 MiB safety limit."
        }
        return nativeDecodeModelPayload(input)
            ?: throw IllegalArgumentException("S5 model payload decoding failed.")
    }

    /**
     * Returns matrices concatenated in matrix-index order. Each matrix is
     * axis1Count rows by alignUp(axis0Count, 8) columns. The unused padded
     * columns are zero-filled.
     *
     * Input is shaped [axis0][axis1][matrix], with matrix as the innermost axis.
     */
    fun packMatrixBank(
        interleavedValues: FloatArray,
        axis0Count: Int,
        axis1Count: Int,
        matrixCount: Int
    ): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(axis0Count > 0 && axis1Count > 0 && matrixCount > 0)
        val expected = axis0Count.toLong() * axis1Count.toLong() * matrixCount.toLong()
        require(expected == interleavedValues.size.toLong()) {
            "Expected $expected values, received ${interleavedValues.size}."
        }
        return nativePackMatrixBank(
            interleavedValues,
            axis0Count,
            axis1Count,
            matrixCount
        ) ?: throw IllegalStateException("S5 matrix packing failed.")
    }


    /**
     * Decodes an S5API *F32 or *F16 Base64-tagged tensor string to FloatArray.
     * String is restricted to ASCII, as required by the binary encoding.
     */
    fun decodeTypedFloatArray(encoded: String): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(encoded.length >= 4 && encoded.all { it.code in 0x00..0x7f }) {
            "Typed S5 tensor data must be ASCII."
        }
        return nativeDecodeTypedFloatArray(encoded.toByteArray(Charsets.US_ASCII))
            ?: throw IllegalArgumentException("Malformed or unsupported S5 float tensor.")
    }

    /** Decodes an S5API *S32 Base64-tagged tensor string to IntArray. */
    fun decodeTypedInt32Array(encoded: String): IntArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(encoded.length >= 4 && encoded.all { it.code in 0x00..0x7f }) {
            "Typed S5 tensor data must be ASCII."
        }
        return nativeDecodeTypedInt32Array(encoded.toByteArray(Charsets.US_ASCII))
            ?: throw IllegalArgumentException("Malformed or unsupported S5 int32 tensor.")
    }


    /**
     * Applies the recovered S5API two-plane ACT operator.
     * Input is [valuePlane(count), gatePlane(count)]; both are clamped to [-8, 8].
     * The returned first plane contains the activation result; the second is clamped input.
     */
    fun applyGatedActivation(planes: FloatArray, count: Int, mode: Int = 0): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(count > 0 && count.toLong() * 2L == planes.size.toLong())
        return nativeApplyGatedActivation(planes, count, mode)
            ?: throw IllegalStateException("S5 ACT activation failed.")
    }



    /**
     * Computes the recovered flattened parameter sizes for one recurrent layer/direction.
     * This describes model storage only; it does not execute the recurrent network.
     */
    fun rnnDirectionLayout(
        inputSize: Int,
        hiddenSize: Int,
        numLayers: Int,
        hasBias: Boolean,
        bidirectional: Boolean,
        layerIndex: Int,
        directionIndex: Int
    ): S5RnnDirectionLayout {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(inputSize > 0 && hiddenSize > 0 && numLayers > 0)
        require(layerIndex in 0 until numLayers)
        val directions = if (bidirectional) 2 else 1
        require(directionIndex in 0 until directions)
        val values = nativeRnnDirectionLayout(
            inputSize, hiddenSize, numLayers, hasBias, bidirectional, layerIndex, directionIndex
        ) ?: throw IllegalArgumentException("Invalid or overflowing S5 RNN parameter layout.")
        require(values.size == 10)
        return S5RnnDirectionLayout(
            values[0].toInt(), values[1].toInt(), values[2].toInt(), values[3].toInt(),
            values[4].toInt(), values[5].toInt(), values[6], values[7], values[8], values[9]
        )
    }

    /**
     * Builds an S5API recurrent parameter key such as rnn.weight_ih_l0_reverse.
     * The member suffix must include its leading dot.
     */
    fun buildRecurrentParameterName(
        base: String,
        memberSuffix: String,
        layerIndex: Int,
        reverseDirection: Boolean = false
    ): String {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(base.all { it.code in 0x20..0x7e }) { "Base must be printable ASCII." }
        require(memberSuffix.all { it.code in 0x20..0x7e }) { "Member suffix must be printable ASCII." }
        require(memberSuffix.startsWith(".")) { "Member suffix must start with a dot." }
        require(layerIndex >= 0) { "Layer index must not be negative." }
        return nativeBuildRecurrentParameterName(base, memberSuffix, layerIndex, reverseDirection)
            ?: throw IllegalArgumentException("Could not build S5 recurrent parameter name.")
    }


    /**
     * Hashes a full S5API model-object property name into its salted MD5 lookup key.
     * The result is the 16 digest bytes serialized as 32 lowercase hex characters,
     * matching the property-name keys stored in the model JSON object tree.
     */
    fun hashParameterLookupKey(parameterName: String): String {
        check(loaded) { "Native S5 tensor library is not loaded." }
        val nameBytes = parameterName.toByteArray(Charsets.UTF_8)
        require(nameBytes.size <= 1 shl 20) { "Parameter name is unreasonably large." }
        return nativeHashParameterKey(nameBytes)
            ?: throw IllegalArgumentException("Could not hash S5 parameter lookup key.")
    }

    /**
     * Builds then hashes one recurrent tensor property name, e.g.
     * rnn.weight_ih_l0_reverse -> its 32-character object-tree key.
     */
    fun buildRecurrentParameterLookupKey(
        base: String,
        memberSuffix: String,
        layerIndex: Int,
        reverseDirection: Boolean = false
    ): String {
        val propertyName = buildRecurrentParameterName(
            base, memberSuffix, layerIndex, reverseDirection
        )
        return hashParameterLookupKey(propertyName)
    }

    /**
     * Runs the recovered residual depthwise/MLP block from FUN_1800c5d50.
     * historyRows: [channel][7][position], depthwise weights: [channel][49].
     * expand weights: [expandedFeature][channel], project weights: [channel][expandedFeature].
     * Input and output/residual tensors are [channel][position].
     */
    fun runResidualDepthwiseMlpBlock(
        historyRows: FloatArray,
        depthwiseWeights: FloatArray,
        expandWeights: FloatArray,
        expandedBiasA: FloatArray,
        expandedBiasB: FloatArray,
        projectWeights: FloatArray,
        residualInput: FloatArray,
        residualScale: FloatArray,
        residualBias: FloatArray?,
        channels: Int,
        positions: Int,
        expandedFeatures: Int,
        epsilon: Float
    ): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(channels > 0 && expandedFeatures > 0 && expandedFeatures % channels == 0) {
            "Expanded feature count must be a positive multiple of channels."
        }
        val shape = S5MegpoidResidualBlockShape(
            channels = channels,
            expansionMultiplier = expandedFeatures / channels,
            positions = positions
        )
        shape.validateInputs(
            historyRows = historyRows,
            depthwiseWeights = depthwiseWeights,
            expandWeights = expandWeights,
            expandedBiasA = expandedBiasA,
            expandedBiasB = expandedBiasB,
            projectWeights = projectWeights,
            residualInput = residualInput,
            residualScale = residualScale,
            residualBias = residualBias,
            epsilon = epsilon
        )
        return nativeRunResidualDwMlpBlock(
            historyRows, depthwiseWeights, expandWeights, expandedBiasA, expandedBiasB,
            projectWeights, residualInput, residualScale, residualBias,
            channels, positions, expandedFeatures, epsilon
        ) ?: throw IllegalArgumentException("S5 residual depthwise/MLP block failed.")
    }

    /**
     * Converts VTMG [bank][input][paddedOutput] storage into row-major
     * [bank][output][input] matrices used by the native GEMM bridge.
     */
    fun convertVtmgBankWeightsForV0Naive(
        packedWeights: FloatArray,
        outputFeatures: Int,
        inputFeatures: Int,
        paddedOutputFeatures: Int,
        banks: Int
    ): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(outputFeatures > 0 && inputFeatures > 0 && banks > 0)
        require(paddedOutputFeatures >= outputFeatures && paddedOutputFeatures % 8 == 0)
        val expectedSource = banks.toLong() * inputFeatures.toLong() * paddedOutputFeatures.toLong()
        val expectedDestination = banks.toLong() * outputFeatures.toLong() * inputFeatures.toLong()
        require(expectedSource == packedWeights.size.toLong()) {
            "Packed VTMG matrix length does not match its dimensions."
        }
        require(expectedDestination <= Int.MAX_VALUE.toLong()) {
            "Converted GEMM weights exceed the supported array size."
        }
        require(packedWeights.all { it.isFinite() }) {
            "Packed VTMG weights contain a non-finite value."
        }
        return nativeVtmgBankToV0NaiveA(
            packedWeights, outputFeatures, inputFeatures, paddedOutputFeatures, banks
        ) ?: throw IllegalArgumentException("Could not convert VTMG weights to v0_naive layout.")
    }

    /**
     * Executes S5API C72D0: endpoint-clamped 2x interpolation followed by
     * a three-tap projection. Input/output tensors are channel-major.
     */
    fun applyUpsample2Conv3Projection(
        input: FloatArray,
        weights: FloatArray,
        bias: FloatArray?,
        inputChannels: Int,
        outputChannels: Int,
        positions: Int
    ): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(inputChannels > 0 && outputChannels > 0 && positions > 0)
        val expectedInput = inputChannels.toLong() * positions.toLong()
        val expectedWeights = outputChannels.toLong() * inputChannels.toLong() * 3L
        val expectedOutput = outputChannels.toLong() * positions.toLong() * 2L
        require(expectedInput == input.size.toLong()) {
            "Input length does not match [inputChannel][position]."
        }
        require(expectedWeights == weights.size.toLong()) {
            "Weight length does not match [outputChannel][inputChannel*3]."
        }
        require(bias == null || bias.size == outputChannels) {
            "Bias must contain one value per output channel."
        }
        require(expectedOutput <= Int.MAX_VALUE.toLong()) {
            "Upsample projection output exceeds the supported array size."
        }
        require(input.all { it.isFinite() } && weights.all { it.isFinite() } &&
            (bias == null || bias.all { it.isFinite() })) {
            "Upsample projection parameters contain a non-finite value."
        }
        return nativeUpsample2Conv3Projection(
            input, weights, bias, inputChannels, outputChannels, positions
        ) ?: throw IllegalArgumentException("S5 2x upsample/3-tap projection failed.")
    }

    /**
     * Executes S5API C5440: zero-padded stride-two Conv1D.
     * Output length follows the recovered native kernel-width expression.
     */
    fun applyStride2Conv1dProjection(
        input: FloatArray,
        weights: FloatArray,
        bias: FloatArray?,
        inputChannels: Int,
        outputChannels: Int,
        positions: Int,
        kernelWidth: Int
    ): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(inputChannels > 0 && outputChannels > 0 && positions > 0 && kernelWidth > 0)
        val expectedInput = inputChannels.toLong() * positions.toLong()
        val expectedWeights = outputChannels.toLong() * inputChannels.toLong() * kernelWidth.toLong()
        val outputPositions = (positions.toLong() - (kernelWidth.toLong() % 2L)) / 2L + 1L
        val expectedOutput = outputChannels.toLong() * outputPositions
        require(expectedInput == input.size.toLong()) {
            "Input length does not match [inputChannel][position]."
        }
        require(expectedWeights == weights.size.toLong()) {
            "Weight length does not match [outputChannel][inputChannel][kernelTap]."
        }
        require(bias == null || bias.size == outputChannels) {
            "Bias must contain one value per output channel."
        }
        require(expectedOutput in 1..Int.MAX_VALUE.toLong()) {
            "Stride-2 Conv1D output exceeds the supported array size."
        }
        require(input.all { it.isFinite() } && weights.all { it.isFinite() } &&
            (bias == null || bias.all { it.isFinite() })) {
            "Stride-2 projection parameters contain a non-finite value."
        }
        return nativeStride2Conv1dProjection(
            input, weights, bias, inputChannels, outputChannels, positions, kernelWidth
        ) ?: throw IllegalArgumentException("S5 stride-2 Conv1D projection failed.")
    }

    /**
     * Runs the banked linear projection recovered in FUN_1800c6390.
     * Weights are [bank][outputFeature][inputFeature]; input is [inputFeature][position].
     * Output is [outputFeature][position][bank]. Bias may be null.
     */
    fun applyBankedLinearProjection(
        weights: FloatArray,
        weightRowStride: Int,
        weightBankStride: Int,
        input: FloatArray,
        bias: FloatArray?,
        inputFeatures: Int,
        outputFeatures: Int,
        positions: Int,
        banks: Int
    ): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(inputFeatures > 0 && outputFeatures > 0 && positions > 0 && banks > 0)
        require(weightRowStride >= inputFeatures)
        require(weightBankStride.toLong() >= (outputFeatures - 1L) * weightRowStride + inputFeatures)
        val weightsRequired = (banks - 1L) * weightBankStride +
            (outputFeatures - 1L) * weightRowStride + inputFeatures
        require(weightsRequired <= weights.size.toLong())
        require(inputFeatures.toLong() * positions <= input.size.toLong())
        require(bias == null || bias.size >= outputFeatures)
        return nativeApplyBankedLinear(
            weights, weightRowStride, weightBankStride, input, bias,
            inputFeatures, outputFeatures, positions, banks
        ) ?: throw IllegalArgumentException("S5 banked linear projection failed.")
    }

    /**
     * Executes the recovered S5API v0_naive row-major matrix primitive:
     * C = alpha * A * B + beta * C. Strides count float elements.
     */
    fun gemmRowMajor(
        a: FloatArray,
        b: FloatArray,
        c: FloatArray,
        m: Int,
        n: Int,
        k: Int,
        alpha: Float = 1.0f,
        lda: Int = k,
        ldb: Int = n,
        beta: Float = 0.0f,
        ldc: Int = n
    ): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(m > 0 && n > 0 && k >= 0)
        require(lda >= k && ldb >= n && ldc >= n)
        val aRequired = if (k == 0) 0L else (m - 1L) * lda + k
        val bRequired = if (k == 0) 0L else (k - 1L) * ldb + n
        val cRequired = (m - 1L) * ldc + n
        require(aRequired <= a.size.toLong() && bRequired <= b.size.toLong() &&
            cRequired <= c.size.toLong()) { "Input or output buffers are too small for the requested GEMM." }
        return nativeGemmRowMajor(a, b, c, m, n, k, alpha, lda, ldb, beta, ldc)
            ?: throw IllegalArgumentException("S5 row-major GEMM failed.")
    }

    /**
     * Applies the recovered 7x7 depthwise-convolution scalar kernel.
     * inputRows contains seven consecutive row-major rows, each exactly width samples.
     * weights contains 49 row-major coefficients. The result contains width samples.
     */
    fun depthwiseConv7x7Reflect(inputRows: FloatArray, weights: FloatArray, width: Int): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(width >= 7)
        require(width.toLong() * 7L == inputRows.size.toLong()) {
            "Expected " + (width.toLong() * 7L) + " input samples, received " + inputRows.size + "."
        }
        require(weights.size == 49) { "A 7x7 depthwise kernel requires 49 weights." }
        return nativeDepthwiseConv7x7Reflect(inputRows, weights, width)
            ?: throw IllegalStateException("S5 7x7 depthwise convolution failed.")
    }


    /**
     * Applies S5API FUN_1800d8720: dst = (dst + bias) * scale + residual.
     * Both arrays must have the same non-zero length.
     */

    /**
     * Applies the recovered S5API scalar GELU operator.
     * x = scale * input + bias; output = x * sigmoid(1.5957692 * (x + 0.044715*x^3)).
     */
    fun applyGelu(values: FloatArray, scale: Float = 1.0f, bias: Float = 0.0f): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(values.isNotEmpty())
        return nativeApplyGelu(values, scale, bias)
            ?: throw IllegalStateException("S5 GELU activation failed.")
    }

    fun residualAffineAdd(
        dst: FloatArray,
        residual: FloatArray,
        scale: Float,
        bias: Float
    ): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(dst.isNotEmpty() && dst.size == residual.size)
        return nativeResidualAffineAdd(dst, residual, scale, bias)
            ?: throw IllegalStateException("S5 residual affine operation failed.")
    }


    /**
     * Completes the scalar normalization statistics stage recovered in FUN_1800c5d50.
     * Returns mean and 1/sqrt(max(sumSquares/count - mean^2, 0) + epsilon).
     */
    fun computeMeanAndInverseStd(
        sum: Float,
        sumSquares: Float,
        count: Int,
        epsilon: Float
    ): Pair<Float, Float> {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(count > 0 && epsilon >= 0.0f)
        val result = nativeComputeMeanInvStd(sum, sumSquares, count, epsilon)
            ?: throw IllegalArgumentException("Invalid normalization statistics.")
        check(result.size == 2)
        return result[0] to result[1]
    }

    /** Returns [sum, sumSquares] for the input vector (MRW_LNSTATS primitive). */
    fun reduceSumAndSquares(values: FloatArray): Pair<Float, Float> {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(values.isNotEmpty())
        val result = nativeReduceSumAndSquares(values)
            ?: throw IllegalStateException("S5 stats reduction failed.")
        check(result.size == 2)
        return result[0] to result[1]
    }

    /**
     * Creates a persistent native copy of all nine named-layer weight/bias
     * descriptor pairs. The returned handle owns its arena until close().
     */
    fun createNamedLayerParameterSet(
        weights: Array<FloatArray>,
        biases: Array<FloatArray>,
        axis0Counts: IntArray,
        axis1Counts: IntArray,
        matrixCounts: IntArray,
        descriptorPairOffsets: IntArray
    ): S5MegpoidNativeParameterSet {
        check(loaded) { "Native S5 tensor library is not loaded." }
        val count = S5MegpoidNamedLayer.entries.size
        require(weights.size == count && biases.size == count &&
            axis0Counts.size == count && axis1Counts.size == count &&
            matrixCounts.size == count && descriptorPairOffsets.size == count) {
            "Exactly $count named-layer weight/bias pairs are required."
        }
        val handle = nativeCreateNamedLayerParameterSet(
            weights, biases, axis0Counts, axis1Counts, matrixCounts, descriptorPairOffsets
        )
        check(handle != 0L) {
            "Native S5 named-layer descriptor preparation failed."
        }
        return S5MegpoidNativeParameterSet(handle)
    }

    internal fun getNamedLayerParameterShape(
        handle: Long,
        layerIndex: Int
    ): S5MegpoidNativeLayerShape {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(handle != 0L)
        require(layerIndex in S5MegpoidNamedLayer.entries.indices)
        val values = nativeGetNamedLayerParameterShape(handle, layerIndex)
            ?: throw IllegalStateException("Could not read native named-layer descriptor pair.")
        check(values.size == 4)
        return S5MegpoidNativeLayerShape(
            axis0Count = values[0],
            axis1Count = values[1],
            paddedAxis0Count = values[2],
            matrixCount = values[3]
        )
    }

    internal fun destroyNamedLayerParameterSet(handle: Long) {
        if (handle != 0L && loaded) nativeDestroyNamedLayerParameterSet(handle)
    }

    private external fun nativeRunResidualDwMlpBlock(
        historyRows: FloatArray, depthwiseWeights: FloatArray,
        expandWeights: FloatArray, expandedBiasA: FloatArray, expandedBiasB: FloatArray,
        projectWeights: FloatArray, residualInput: FloatArray,
        residualScale: FloatArray, residualBias: FloatArray?,
        channels: Int, positions: Int, expandedFeatures: Int, epsilon: Float
    ): FloatArray?
    private external fun nativeVtmgBankToV0NaiveA(
        packedWeights: FloatArray,
        outputFeatures: Int,
        inputFeatures: Int,
        paddedOutputFeatures: Int,
        banks: Int
    ): FloatArray?
    private external fun nativeUpsample2Conv3Projection(
        input: FloatArray, weights: FloatArray, bias: FloatArray?,
        inputChannels: Int, outputChannels: Int, positions: Int
    ): FloatArray?
    private external fun nativeStride2Conv1dProjection(
        input: FloatArray, weights: FloatArray, bias: FloatArray?,
        inputChannels: Int, outputChannels: Int, positions: Int, kernelWidth: Int
    ): FloatArray?
    private external fun nativeApplyBankedLinear(
        weights: FloatArray, weightRowStride: Int, weightBankStride: Int,
        input: FloatArray, bias: FloatArray?,
        inputFeatures: Int, outputFeatures: Int, positions: Int, banks: Int
    ): FloatArray?
    private external fun nativeGemmRowMajor(
        a: FloatArray, b: FloatArray, c: FloatArray,
        m: Int, n: Int, k: Int, alpha: Float, lda: Int, ldb: Int, beta: Float, ldc: Int
    ): FloatArray?
    private external fun nativeRnnDirectionLayout(
        inputSize: Int, hiddenSize: Int, numLayers: Int, hasBias: Boolean,
        bidirectional: Boolean, layerIndex: Int, directionIndex: Int
    ): LongArray?
    private external fun nativeBuildRecurrentParameterName(base: String, memberSuffix: String, layerIndex: Int, reverseDirection: Boolean): String?
    private external fun nativeHashParameterKey(nameBytes: ByteArray): String?
    private external fun nativeResidualAffineAdd(dst: FloatArray, residual: FloatArray, scale: Float, bias: Float): FloatArray?
    private external fun nativeDepthwiseConv7x7Reflect(inputRows: FloatArray, weights: FloatArray, width: Int): FloatArray?
    private external fun nativeApplyGelu(values: FloatArray, scale: Float, bias: Float): FloatArray?
    private external fun nativeComputeMeanInvStd(sum: Float, sumSquares: Float, count: Int, epsilon: Float): FloatArray?
    private external fun nativeReduceSumAndSquares(values: FloatArray): FloatArray?
    private external fun nativeCreateNamedLayerParameterSet(
        weights: Array<FloatArray>,
        biases: Array<FloatArray>,
        axis0Counts: IntArray,
        axis1Counts: IntArray,
        matrixCounts: IntArray,
        descriptorPairOffsets: IntArray
    ): Long
    private external fun nativeGetNamedLayerParameterShape(handle: Long, layerIndex: Int): IntArray?
    private external fun nativeDestroyNamedLayerParameterSet(handle: Long)
    private external fun nativeApplyGatedActivation(planes: FloatArray, count: Int, mode: Int): FloatArray?
    private external fun nativeDecodeTypedFloatArray(encoded: ByteArray): FloatArray?
    private external fun nativeDecodeTypedInt32Array(encoded: ByteArray): IntArray?
    private external fun nativeAbiVersion(): Int
    private external fun nativePackMatrixBank(
        source: FloatArray,
        axis0Count: Int,
        axis1Count: Int,
        matrixCount: Int
    ): FloatArray?

    /** Packs one contiguous [axis1][axis0] matrix into [axis1][alignUp(axis0, 8)]. */
    fun packRowMajor(values: FloatArray, axis0Count: Int, axis1Count: Int): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(axis0Count > 0 && axis1Count > 0)
        val expected = axis0Count.toLong() * axis1Count.toLong()
        require(expected == values.size.toLong()) {
            "Expected $expected values, received ${values.size}."
        }
        return nativePackRowMajor(values, axis0Count, axis1Count)
            ?: throw IllegalStateException("S5 row-major packing failed.")
    }


    /** Packs one contiguous [axis0][axis1] matrix as [axis1][alignUp(axis0, 8)]. */
    fun packTransposed(values: FloatArray, axis0Count: Int, axis1Count: Int): FloatArray {
        check(loaded) { "Native S5 tensor library is not loaded." }
        require(axis0Count > 0 && axis1Count > 0)
        val expected = axis0Count.toLong() * axis1Count.toLong()
        require(expected == values.size.toLong()) {
            "Expected $expected values, received ${values.size}."
        }
        return nativePackTransposed(values, axis0Count, axis1Count)
            ?: throw IllegalStateException("S5 transposed packing failed.")
    }

    private external fun nativePackTransposed(
        source: FloatArray,
        axis0Count: Int,
        axis1Count: Int
    ): FloatArray?
    private external fun nativePackRowMajor(
        source: FloatArray,
        axis0Count: Int,
        axis1Count: Int
    ): FloatArray?
    private external fun nativeParseContainerHeader(
        header: ByteArray,
        totalFileSize: Long
    ): LongArray?
    private external fun nativeDecodeModelPayload(input: ByteArray): ByteArray?
}
