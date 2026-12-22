package com.kmj.vea.engine

/**
 * Full Dense -> Temporal -> Alternate -> Residual sequence path selected by
 * AI Megpoid V7 render-root byte +0x59.
 *
 * Native order:
 *   Dense + global normalization
 *   Temporal[0], Temporal[1], Temporal[2]
 *   Residual row 3
 *   Alternate[0] -> Residual row 2
 *   Alternate[1] -> Residual row 1
 *   Alternate[2] -> Residual row 0
 *
 * Each Alternate stage doubles the current position count, unlike the
 * standard Banked branch whose output is interleaved by bank count.
 */
/**
 * Geometry-only execution plan for one complete Alternate VTB2 sequence pass.
 * Building it is stateless and must succeed before the residual history rows
 * are touched.
 */
data class S5MegpoidSequenceFrameExecutionPlan(
    val inputPositions: Int,
    val temporalOutputPositions: List<Int>,
    val residualRow3InputPositions: Int,
    val alternateOutputPositions: List<Int>,
    val residualRowsAfterAlternate: List<Int>,
    val outputPositions: Int
)

class S5MegpoidAlternateSequenceTransitionPipeline(
    private val denseStage: S5MegpoidDenseNormalizationStage,
    temporalStages: List<S5MegpoidTemporalStridedConvolution>,
    alternateStages: List<S5MegpoidAlternateTemporalProjection>,
    private val residualExecutor: S5MegpoidResidualBlockExecutor
) {
    private val temporal = temporalStages.toList()
    private val alternate = alternateStages.toList()

    init {
        val transitions = S5MegpoidRuntimeBlockFactoryKeys.BLOCK_ROWS - 1
        require(temporal.size == transitions) {
            "The Megpoid V7 graph requires exactly $transitions forward Temporal stages."
        }
        require(alternate.size == transitions) {
            "The Megpoid V7 Alternate graph requires exactly $transitions reverse stages."
        }
        require(denseStage.normalization.features == temporal.first().inputFeatures) {
            "Dense output width must match Temporal[0] input width."
        }

        var activeFeatures = denseStage.normalization.features
        temporal.forEachIndexed { index, stage ->
            require(stage.inputFeatures == activeFeatures) {
                "Temporal[$index] input width does not match the preceding feature stage."
            }
            activeFeatures = stage.outputFeatures
        }
        require(activeFeatures == residualExecutor.channels) {
            "The final Temporal output must match the residual block channel count."
        }
        alternate.forEachIndexed { index, stage ->
            require(stage.inputFeatures == residualExecutor.channels &&
                stage.outputFeatures == residualExecutor.channels) {
                "Alternate[$index] must preserve the active residual channel width."
            }
        }
    }

    val inputFeatures: Int get() = denseStage.projection.inputFeatures
    val outputFeatures: Int get() = residualExecutor.channels
    val reverseTransitionCount: Int get() = alternate.size

    /**
     * Reports the exact position count produced by the configured
     * Temporal -> Alternate topology, before the separate multi-part
     * output-head interpolation and reduction.
     *
     * The three native stride-2 Temporal stages followed by three
     * position-doubling Alternate stages produce an eight-position-aligned
     * result. This is not the FFT complex-bin count.
     */
    fun buildFrameExecutionPlan(inputPositions: Int): S5MegpoidSequenceFrameExecutionPlan {
        require(inputPositions > 0) {
            "Sequence input position count must be positive."
        }

        var positions = inputPositions
        val temporalPositions = ArrayList<Int>(temporal.size)
        temporal.forEachIndexed { index, stage ->
            val nextPositions = stage.outputPositions(positions)
            require(nextPositions > 0) {
                "Temporal[$index] would produce an empty position axis."
            }
            temporalPositions += nextPositions
            positions = nextPositions
        }
        require(positions >= S5MegpoidResidualBlockShape.KERNEL_WIDTH) {
            "Temporal stages would leave $positions positions; Residual row 3 requires at least " +
                S5MegpoidResidualBlockShape.KERNEL_WIDTH + "."
        }

        val residualRow3Positions = positions
        val alternatePositions = ArrayList<Int>(alternate.size)
        val residualRows = ArrayList<Int>(alternate.size)
        alternate.forEachIndexed { index, stage ->
            val nextPositions = stage.outputPositions(positions)
            require(nextPositions > 0) {
                "Alternate[$index] would produce an empty position axis."
            }
            alternatePositions += nextPositions
            residualRows += S5MegpoidRuntimeBlockFactoryKeys.BLOCK_ROWS - 2 - index
            positions = nextPositions
        }

        return S5MegpoidSequenceFrameExecutionPlan(
            inputPositions = inputPositions,
            temporalOutputPositions = temporalPositions.toList(),
            residualRow3InputPositions = residualRow3Positions,
            alternateOutputPositions = alternatePositions.toList(),
            residualRowsAfterAlternate = residualRows.toList(),
            outputPositions = positions
        )
    }

    fun outputPositions(inputPositions: Int): Int =
        buildFrameExecutionPlan(inputPositions).outputPositions

    /**
     * Runs the complete native-layout VTB2 Dense input assembled from ordered
     * prefix lanes and the trailing phone panel. This is the production-shaped
     * entry point once native lane providers have been bound to the renderer.
     *
     * Unlike [runPhoneFeatureMatrix], this method does not assume the phone
     * panel alone spans the model's complete Dense input feature width.
     */
    @Synchronized
    fun runDenseInputFrame(
        inputFrame: S5MegpoidDenseInputFrame,
        epsilon: Float = S5MegpoidResidualBlockShape.DEFAULT_EPSILON,
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel,
        alternateKernel: S5MegpoidAlternateProjectionKernel =
            DefaultS5MegpoidAlternateProjectionKernel
    ): S5MegpoidSequenceTransitionOutput {
        require(inputFrame.inputFeatures == inputFeatures) {
            "Native Dense input has ${inputFrame.inputFeatures} features; " +
                "the loaded VTB2 model requires $inputFeatures."
        }
        return run(
            input = inputFrame.copyFeatureMajorValues(),
            inputPositions = inputFrame.positions,
            epsilon = epsilon,
            gemm = gemm,
            statistics = statistics,
            alternateKernel = alternateKernel
        )
    }

    /**
     * Compatibility/event-only entry point. It is valid only when the supplied
     * phone matrix is already the complete Dense input; native c7ad0 normally
     * assembles additional prefix lanes before its +0x4B8 panel.
     */
    @Synchronized
    fun runPhoneFeatureMatrix(
        phoneMatrix: S5ApiDefaultPhoneFeatureMatrix,
        epsilon: Float = S5MegpoidResidualBlockShape.DEFAULT_EPSILON,
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel,
        alternateKernel: S5MegpoidAlternateProjectionKernel =
            DefaultS5MegpoidAlternateProjectionKernel
    ): S5MegpoidSequenceTransitionOutput {
        require(phoneMatrix.rowCount > 0) { "The phone feature matrix is empty." }
        require(phoneMatrix.rowWidth == inputFeatures) {
            "Phone feature width ${phoneMatrix.rowWidth} does not match Dense input width $inputFeatures."
        }
        require(phoneMatrix.rowCount >= minimumInputPositionsForResidualHistory()) {
            "The phone feature sequence is too short for the Temporal and residual stages."
        }
        return run(
            input = phoneMatrix.toFeatureMajor(),
            inputPositions = phoneMatrix.rowCount,
            epsilon = epsilon,
            gemm = gemm,
            statistics = statistics,
            alternateKernel = alternateKernel
        )
    }

    @Synchronized
    fun run(
        input: FloatArray,
        inputPositions: Int,
        epsilon: Float = S5MegpoidResidualBlockShape.DEFAULT_EPSILON,
        gemm: S5MegpoidGemmKernel = NativeS5MegpoidGemmKernel,
        statistics: S5MegpoidStatisticsKernel = NativeS5MegpoidStatisticsKernel,
        alternateKernel: S5MegpoidAlternateProjectionKernel =
            DefaultS5MegpoidAlternateProjectionKernel
    ): S5MegpoidSequenceTransitionOutput {
        require(inputPositions > 0)
        require(input.size.toLong() == inputFeatures.toLong() * inputPositions.toLong()) {
            "Dense input must contain inputFeatures * inputPositions values."
        }
        require(epsilon.isFinite() && epsilon >= 0.0f)

        // Compute every temporal/reverse-stage position before invoking the
        // residual executor, whose history rings are stateful.
        val framePlan = buildFrameExecutionPlan(inputPositions)
        var features = denseStage.forward(input, inputPositions, gemm, statistics)
        var featureCount = denseStage.normalization.features
        var positions = inputPositions
        require(features.size.toLong() == featureCount.toLong() * positions.toLong()) {
            "Dense/normalization stage returned an unexpected tensor shape."
        }

        temporal.forEachIndexed { index, stage ->
            check(stage.inputFeatures == featureCount) {
                "Temporal[$index] input feature count changed after pipeline construction."
            }
            val nextPositions = framePlan.temporalOutputPositions[index]
            check(stage.outputPositions(positions) == nextPositions) {
                "Temporal[$index] position geometry changed after preflight."
            }
            val nextFeatures = stage.project(features, positions, gemm)
            val expected = stage.outputFeatures.toLong() * nextPositions.toLong()
            require(nextFeatures.size.toLong() == expected) {
                "Temporal[$index] returned ${nextFeatures.size} values; expected $expected."
            }
            features = nextFeatures
            featureCount = stage.outputFeatures
            positions = nextPositions
        }

        check(positions == framePlan.residualRow3InputPositions) {
            "Temporal output position count differs from the preflighted Residual row 3 input."
        }
        check(featureCount == residualExecutor.channels)

        // Native dispatcher executes Residual row 3 before any reverse operator.
        features = residualExecutor.runTransitionRow(
            transitionRow = S5MegpoidRuntimeBlockFactoryKeys.BLOCK_ROWS - 1,
            residualInput = features,
            epsilon = epsilon
        )

        // Each Alternate stage doubles positions and is immediately followed
        // by the next lower residual row.
        alternate.forEachIndexed { index, stage ->
            check(stage.inputFeatures == featureCount)
            val nextPositions = framePlan.alternateOutputPositions[index]
            check(stage.outputPositions(positions) == nextPositions) {
                "Alternate[$index] position geometry changed after preflight."
            }
            val alternateOutput = alternateKernel.project(
                stage = stage,
                input = features,
                inputPositions = positions,
                gemm = gemm
            )
            val expected = stage.outputFeatures.toLong() * nextPositions.toLong()
            require(alternateOutput.size.toLong() == expected) {
                "Alternate[$index] returned ${alternateOutput.size} values; expected $expected."
            }

            val residualRow = framePlan.residualRowsAfterAlternate[index]
            features = residualExecutor.runTransitionRow(
                transitionRow = residualRow,
                residualInput = alternateOutput,
                epsilon = epsilon
            )
            featureCount = residualExecutor.channels
            positions = nextPositions
        }

        check(positions == framePlan.outputPositions) {
            "Executed Temporal/Alternate position count differs from the preflighted frame plan."
        }
        return S5MegpoidSequenceTransitionOutput(features, featureCount, positions)
    }

    /**
     * Finds the smallest event-position window whose configured Temporal /
     * Alternate sequence topology produces at least [minimumOutputPositions].
     * This is a geometry-only preflight; it does not touch residual history.
     */
    fun minimumInputPositionsForOutputAtLeast(minimumOutputPositions: Int): Int {
        require(minimumOutputPositions > 0) {
            "Required sequence output position count must be positive."
        }
        var high = minimumInputPositionsForResidualHistory()
        while (outputPositions(high) < minimumOutputPositions) {
            require(high <= Int.MAX_VALUE / 2) {
                "Configured sequence stages cannot reach the required output position count."
            }
            high *= 2
        }
        var low = 1
        while (low < high) {
            val middle = low + (high - low) / 2
            if (outputPositions(middle) >= minimumOutputPositions) high = middle
            else low = middle + 1
        }
        return low
    }

    /** Smallest input length whose three stride-2 Temporal stages leave 7 positions. */
    fun minimumInputPositionsForResidualHistory(): Int {
        val requiredOutput = S5MegpoidResidualBlockShape.KERNEL_WIDTH
        fun outputAfterTemporal(inputPositions: Int): Int =
            temporal.fold(inputPositions) { positions, stage ->
                stage.outputPositions(positions)
            }

        var high = requiredOutput
        while (outputAfterTemporal(high) < requiredOutput) {
            require(high <= Int.MAX_VALUE / 2) {
                "Configured Temporal stages cannot produce a valid residual history window."
            }
            high *= 2
        }
        var low = 1
        while (low < high) {
            val middle = low + (high - low) / 2
            if (outputAfterTemporal(middle) >= requiredOutput) high = middle
            else low = middle + 1
        }
        return low
    }

    @Synchronized
    fun resetHistory() = residualExecutor.resetHistory()

    companion object {
        fun fromModelStages(
            denseStage: S5MegpoidDenseNormalizationStage,
            temporalStages: List<S5MegpoidTemporalStridedConvolution>,
            alternateStages: List<S5MegpoidAlternateTemporalProjection>,
            residualExecutor: S5MegpoidResidualBlockExecutor
        ): S5MegpoidAlternateSequenceTransitionPipeline =
            S5MegpoidAlternateSequenceTransitionPipeline(
                denseStage = denseStage,
                temporalStages = temporalStages,
                alternateStages = alternateStages,
                residualExecutor = residualExecutor
            )
    }
}
