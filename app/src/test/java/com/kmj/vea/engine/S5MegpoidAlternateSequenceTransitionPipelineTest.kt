package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidAlternateSequenceTransitionPipelineTest {
    private data class BlockCall(val row: Int, val column: Int)

    private class IdentityResidualNode(
        override val row: Int,
        override val column: Int,
        override val channels: Int,
        private val calls: MutableList<BlockCall>
    ) : S5MegpoidResidualBlockNode {
        override fun runChunk(residualInput: FloatArray, epsilon: Float): FloatArray {
            calls += BlockCall(row, column)
            return residualInput.copyOf()
        }
        override fun resetHistory() = Unit
    }

    private data class Fixture(
        val pipeline: S5MegpoidAlternateSequenceTransitionPipeline,
        val calls: MutableList<BlockCall>
    )

    private class RecordingAlternateKernel(
        private val inputPositions: MutableList<Int>
    ) : S5MegpoidAlternateProjectionKernel {
        override fun project(
            stage: S5MegpoidAlternateTemporalProjection,
            input: FloatArray,
            inputPositions: Int,
            gemm: S5MegpoidGemmKernel
        ): FloatArray {
            this.inputPositions += inputPositions
            return stage.project(input, inputPositions, gemm)
        }
    }

    private fun fixture(): Fixture {
        val channels = 32
        val dense = S5MegpoidDenseNormalizationStage(
            projection = S5MegpoidDenseProjection(
                inputFeatures = channels,
                outputFeatures = channels,
                weights = FloatArray(channels * channels),
                bias = null
            ),
            normalization = S5MegpoidGlobalFeatureNormalization(
                features = channels,
                scale = FloatArray(channels) { 1f },
                bias = FloatArray(channels),
                epsilon = 1.0e-6f
            )
        )
        val temporal = List(3) {
            S5MegpoidTemporalStridedConvolution(
                inputFeatures = channels,
                outputFeatures = channels,
                kernelSize = 3,
                weights = FloatArray(channels * channels * 3),
                bias = FloatArray(channels)
            )
        }
        val alternate = List(3) {
            S5MegpoidAlternateTemporalProjection(
                inputFeatures = channels,
                outputFeatures = channels,
                weights = FloatArray(channels * channels * 3),
                bias = FloatArray(channels)
            )
        }
        val calls = mutableListOf<BlockCall>()
        val nodes = buildList {
            for (row in 0 until S5MegpoidRuntimeBlockFactoryKeys.BLOCK_ROWS) {
                for (column in 0 until S5MegpoidRuntimeBlockFactoryKeys.BLOCK_COLUMNS) {
                    add(IdentityResidualNode(row, column, channels, calls))
                }
            }
        }
        val residual = S5MegpoidResidualBlockExecutor(nodes)

        return Fixture(
            S5MegpoidAlternateSequenceTransitionPipeline.fromModelStages(
                denseStage = dense,
                temporalStages = temporal,
                alternateStages = alternate,
                residualExecutor = residual
            ),
            calls
        )
    }

    @Test
    fun computesMinimumInputLengthForThreeTemporalStagesAndSevenSlotResidualHistory() {
        val fixture = fixture()
        assertEquals(49, fixture.pipeline.minimumInputPositionsForResidualHistory())
    }

    @Test
    fun executesResidualRowsInNativeReverseOrderAndDoublesAtEveryAlternateStage() {
        val fixture = fixture()
        val inputPositions = fixture.pipeline.minimumInputPositionsForResidualHistory()
        val alternateInputPositions = mutableListOf<Int>()
        val output = fixture.pipeline.run(
            input = FloatArray(fixture.pipeline.inputFeatures * inputPositions),
            inputPositions = inputPositions,
            gemm = ReferenceS5MegpoidGemmKernel,
            statistics = ReferenceS5MegpoidStatisticsKernel,
            alternateKernel = RecordingAlternateKernel(alternateInputPositions)
        )

        assertEquals(listOf(7, 14, 28), alternateInputPositions)
        assertEquals(
            listOf(
                BlockCall(3, 0), BlockCall(3, 1),
                BlockCall(2, 0), BlockCall(2, 1),
                BlockCall(1, 0), BlockCall(1, 1),
                BlockCall(0, 0), BlockCall(0, 1)
            ),
            fixture.calls
        )
        assertEquals(32, output.channels)
        assertEquals(56, output.positions)
        assertEquals(32 * 56, output.features.size)
    }

    @Test
    fun runsTheCompleteNativeDenseInputFrameThroughTheVtb2Pipeline() {
        val fixture = fixture()
        val inputPositions = fixture.pipeline.minimumInputPositionsForResidualHistory()
        val frame = S5MegpoidDenseInputFrameBuilder.build(
            positions = inputPositions,
            expectedInputFeatures = fixture.pipeline.inputFeatures,
            orderedPrefixPairsInNativeOrder = listOf(
                S5MegpoidDenseInputLanePair(
                    firstLane = FloatArray(inputPositions) { 0.25f },
                    secondLane = FloatArray(inputPositions) { -0.25f }
                )
            ),
            phonePanelFeatureWidth = fixture.pipeline.inputFeatures - 2,
            phonePanelFeatureMajor = FloatArray((fixture.pipeline.inputFeatures - 2) * inputPositions)
        )

        val output = fixture.pipeline.runDenseInputFrame(
            inputFrame = frame,
            gemm = ReferenceS5MegpoidGemmKernel,
            statistics = ReferenceS5MegpoidStatisticsKernel
        )

        assertEquals(32, output.channels)
        assertEquals(56, output.positions)
        assertEquals(8, fixture.calls.size)
    }

    @Test
    fun rejectsASequenceThatCannotReachTheResidualHistoryWindow() {
        val fixture = fixture()
        assertThrows(IllegalArgumentException::class.java) {
            fixture.pipeline.run(
                input = FloatArray(fixture.pipeline.inputFeatures * 48),
                inputPositions = 48,
                gemm = ReferenceS5MegpoidGemmKernel,
                statistics = ReferenceS5MegpoidStatisticsKernel
            )
        }
    }

    @Test
    fun copiesNativeSpectralPrefixFromEveryFeaturePlaneUsingTheOriginal520Stride() {
        val sourcePositions = 520
        val spectralBins = 513
        val features = FloatArray(32 * sourcePositions)
        for (channel in 0 until 32) {
            val offset = channel * sourcePositions
            for (position in 0 until sourcePositions) {
                features[offset + position] = channel * 1000f + position
            }
        }
        val sequence = S5MegpoidSequenceTransitionOutput(
            features = features,
            channels = 32,
            positions = sourcePositions
        )

        val prefix = sequence.prefixPositions(spectralBins)

        assertEquals(32, prefix.channels)
        assertEquals(spectralBins, prefix.positions)
        assertEquals(32 * spectralBins, prefix.features.size)
        assertEquals(512f, prefix.features[512], 0f)
        assertEquals(1512f, prefix.features[spectralBins + 512], 0f)
        assertEquals(31512f, prefix.features[31 * spectralBins + 512], 0f)
        assertEquals(520, sequence.positions)
        assertEquals(31519f, sequence.features[31 * sourcePositions + 519], 0f)
    }

    @Test
    fun rejectsMalformedOrOutOfRangeSequencePrefixes() {
        val valid = S5MegpoidSequenceTransitionOutput(
            features = FloatArray(32 * 520),
            channels = 32,
            positions = 520
        )
        assertThrows(IllegalArgumentException::class.java) {
            valid.prefixPositions(521)
        }
        assertThrows(IllegalArgumentException::class.java) {
            valid.prefixPositions(0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            valid.copy(features = FloatArray(32 * 519)).prefixPositions(513)
        }
    }

    @Test
    fun reportsEightAlignedAlternatePositionsBeforeNativeSpectralPrefixConsumption() {
        val pipeline = fixture().pipeline

        assertEquals(56, pipeline.outputPositions(49))
        assertEquals(520, pipeline.outputPositions(513))
        assertEquals(0, pipeline.outputPositions(513) % 8)
        assertTrue(pipeline.outputPositions(513) != 513)
        assertThrows(IllegalArgumentException::class.java) {
            pipeline.outputPositions(0)
        }
    }

}
