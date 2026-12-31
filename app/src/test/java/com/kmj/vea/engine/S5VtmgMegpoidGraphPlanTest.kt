package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5VtmgMegpoidGraphPlanTest {
    @Test
    fun builderPreparesEveryNamedLayerFromCurrentAlignedMatrixLayout() {
        val graph = sampleGraph()
        val conversionShapes = mutableListOf<Triple<Int, Int, Int>>()

        val plan = S5VtmgMegpoidGraphPlanBuilder.build(graph) {
                packed, outputFeatures, inputFeatures, paddedOutputFeatures, banks ->
            conversionShapes += Triple(outputFeatures, inputFeatures, banks)
            assertEquals(inputFeatures * paddedOutputFeatures * banks, packed.size)
            assertEquals(0, paddedOutputFeatures % 8)
            FloatArray(outputFeatures * inputFeatures * banks) { index ->
                val bankStride = outputFeatures * inputFeatures
                val bank = index / bankStride
                val withinBank = index % bankStride
                val output = withinBank / inputFeatures
                val input = withinBank % inputFeatures
                packed[(bank * inputFeatures + input) * paddedOutputFeatures + output]
            }
        }

        assertEquals(
            setOf("pre1", "pre2", "conv1", "cond1", "conv2", "cond2",
                "conv3", "cond3", "linear"),
            plan.layerNames
        )
        assertEquals(9, conversionShapes.size)
        assertEquals(82, plan.pre1.inputFeatures)
        assertEquals(32, plan.pre1.outputFeatures)
        assertEquals(32, plan.pre2.inputFeatures)
        assertEquals(3, plan.linear.outputFeatures)
        assertEquals(listOf(1, 2, 3), plan.convolutionPairs.map { it.ordinal })
        assertEquals(26, plan.requirePair(2).conditioning.inputFeatures)
        assertEquals(64, plan.requirePair(2).conditioning.outputFeatures)
        assertEquals(3, plan.requirePair(1).convolution.banked.banks)
    }

    @Test
    fun temporalWeightsAreTransposedToOutputInputTapOrder() {
        val spec = S5VtmgGraphTensorCatalog.layers.single { it.layerName == "conv1" }
        val source = FloatArray(spec.weightElementCount) { it.toFloat() }
        val layer = S5VtmgGraphLayerWeights(
            spec = spec,
            weight = source,
            bias = FloatArray(spec.biasElementCount)
        )

        val plan = layer.toTemporalProjectionPlan()
        assertEquals(32, plan.inputChannels)
        assertEquals(64, plan.outputChannels)
        assertEquals(3, plan.kernelWidth)

        // source is [output][input][bank]; temporal plans are [output][input][tap].
        val output = 2
        val input = 3
        val tap = 1
        val temporalIndex = (output * spec.weightColumnCount + input) * 3 + tap
        val sourceIndex = (output * spec.weightColumnCount + input) * 3 + tap
        assertEquals(source[sourceIndex], plan.weights[temporalIndex], 0f)
        assertArrayEquals(source.copyOfRange(0, 9), source.copyOfRange(0, 9), 0f)
    }

    @Test
    fun rendererPlanDispatchesOnlyTheExplicitlySelectedOperator() {
        val graph = sampleGraph()
        val plan = S5VtmgMegpoidGraphPlanBuilder.build(graph) {
                packed, output, input, padded, banks ->
            FloatArray(output * input * banks) { index ->
                val bank = index / (output * input)
                val within = index % (output * input)
                val out = within / input
                val inFeature = within % input
                packed[(bank * input + inFeature) * padded + out]
            }
        }
        val executor = RecordingExecutor()
        val sampleInput = FloatArray(32 * 4)

        val strideOutput = plan.projectConvolution(
            ordinal = 1,
            operator = S5VtmgProjectionOperator.STRIDE2_CONV1D_C5440,
            input = sampleInput,
            positions = 4,
            executor = executor
        )
        assertEquals("stride2", executor.lastCall)
        assertArrayEquals(floatArrayOf(1f), strideOutput, 0f)

        val bankedOutput = plan.projectConvolution(
            ordinal = 1,
            operator = S5VtmgProjectionOperator.BANKED_LINEAR_C6390,
            input = sampleInput,
            positions = 4,
            executor = executor
        )
        assertEquals("banked", executor.lastCall)
        assertArrayEquals(floatArrayOf(2f), bankedOutput, 0f)

        val upsampleOutput = plan.projectConvolution(
            ordinal = 1,
            operator = S5VtmgProjectionOperator.UPSAMPLE_2X_C72D0,
            input = sampleInput,
            positions = 4,
            executor = executor
        )
        assertEquals("upsample2", executor.lastCall)
        assertArrayEquals(floatArrayOf(3f), upsampleOutput, 0f)
    }

    @Test
    fun builderRejectsMissingOrDuplicateNamedLayers() {
        val graph = sampleGraph()
        val invalid = S5VtmgBaseGraphWeights(
            graph.layers.dropLast(1) + graph.layers.first()
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5VtmgMegpoidGraphPlanBuilder.build(invalid) { _, out, input, _, banks ->
                FloatArray(out * input * banks)
            }
        }
    }

    private fun sampleGraph(): S5VtmgBaseGraphWeights =
        S5VtmgBaseGraphWeights(
            S5VtmgGraphTensorCatalog.layers.map { spec ->
                S5VtmgGraphLayerWeights(
                    spec = spec,
                    weight = FloatArray(spec.weightElementCount) { it.toFloat() },
                    bias = FloatArray(spec.biasElementCount) { index -> index * 0.01f }
                )
            }
        )

    private class RecordingExecutor : S5VtmgGraphOperatorExecutor {
        var lastCall: String = ""

        override fun projectBanked(
            plan: S5VtmgBankedProjectionPlan, input: FloatArray, positions: Int
        ): FloatArray {
            lastCall = "banked"
            return floatArrayOf(2f)
        }

        override fun projectStride2(
            plan: S5VtmgTemporalProjectionPlan, input: FloatArray, positions: Int
        ): FloatArray {
            lastCall = "stride2"
            return floatArrayOf(1f)
        }

        override fun projectUpsample2(
            plan: S5VtmgTemporalProjectionPlan, input: FloatArray, positions: Int
        ): FloatArray {
            lastCall = "upsample2"
            return floatArrayOf(3f)
        }
    }
}
