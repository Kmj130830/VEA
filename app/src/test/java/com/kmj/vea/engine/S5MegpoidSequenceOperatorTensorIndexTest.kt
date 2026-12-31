package com.kmj.vea.engine

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidSequenceOperatorTensorIndexTest {
    private class FakeDecoder(private val values: Map<String, FloatArray>) : S5TypedTensorDecoder {
        override fun decodeFloatArray(encoded: String): FloatArray =
            values[encoded]?.copyOf() ?: throw IllegalArgumentException("Unexpected fixture tensor.")
        override fun decodeInt32Array(encoded: String): IntArray = throw IllegalArgumentException("Unused.")
    }
    private data class Fixture(val tree: S5ModelObjectTree, val decoder: S5TypedTensorDecoder)

    private fun fixture(
        tensors: Map<Pair<S5MegpoidSequenceOperatorFactory, Int>, FloatArray>,
        metadata: Map<Pair<S5MegpoidSequenceOperatorFactory, Int>, List<Int>> = emptyMap()
    ): Fixture {
        val decoded = mutableMapOf<String, FloatArray>()

        fun objectJson(shape: List<Int>, encoded: String): String =
            "{\"" + S5MegpoidCarrierFusionModelPath.SHAPE_METADATA_KEY + "\":[" +
                shape.joinToString(",") + "],\"" +
                S5MegpoidCarrierFusionModelPath.TYPED_PAYLOAD_KEY + "\":\"" +
                encoded + "\"}"

        val fields = tensors.entries.map { entry ->
            val key = S5MegpoidSequenceOperatorFactoryKeys.lookupKey(
                entry.key.first, entry.key.second
            )
            val encodedBytes = ByteArray(entry.value.size * 4)
            encodedBytes[0] = (entry.key.second + 1).toByte()
            val encoded = "*F32" + Base64.getEncoder().encodeToString(encodedBytes)
            decoded[encoded] = entry.value
            val dimensions = metadata[entry.key] ?: listOf(entry.value.size)
            "\"" + key + "\":" + objectJson(dimensions, encoded)
        }
        val json = "{\"selected\":{" + fields.joinToString(",") + "}}"
        return Fixture(S5ModelObjectTree.parseUtf8(json), FakeDecoder(decoded))
    }

    @Test fun exposesAllSixSixteenEntryFactoryTables() {
        S5MegpoidSequenceOperatorFactory.entries.forEach {
            assertEquals(16, S5MegpoidSequenceOperatorFactoryKeys.keys(it).size)
        }
        assertEquals("c3d133918cd850510369fb60a88ef3f2",
            S5MegpoidSequenceOperatorFactoryKeys.lookupKey(S5MegpoidSequenceOperatorFactory.TEMPORAL_BIAS, 0))
        assertEquals("df046af48cc4ee1a7c4e19bf5ca56393",
            S5MegpoidSequenceOperatorFactoryKeys.lookupKey(S5MegpoidSequenceOperatorFactory.TEMPORAL_WEIGHTS, 0))
        assertEquals("2afb60a53c85da8f2b1430e47c9409cb",
            S5MegpoidSequenceOperatorFactoryKeys.lookupKey(S5MegpoidSequenceOperatorFactory.BANKED_LINEAR_BIAS, 0))
        assertEquals("650c34b31190b6797bb78a3bdf852de4",
            S5MegpoidSequenceOperatorFactoryKeys.lookupKey(S5MegpoidSequenceOperatorFactory.BANKED_LINEAR_WEIGHTS, 0))
    }

    @Test fun buildsTemporalProjectionFromCorrectWeightAndBiasFactories() {
        val f = fixture(mapOf(
            (S5MegpoidSequenceOperatorFactory.TEMPORAL_WEIGHTS to 0) to FloatArray(12) { it + 1f },
            (S5MegpoidSequenceOperatorFactory.TEMPORAL_BIAS to 0) to floatArrayOf(0.5f, -0.5f)
        ))
        val stage = S5MegpoidSequenceOperatorTensorIndex.build(f.tree)
            .buildTemporalProjection(0, 2, 2, 3, true, f.decoder)
        assertEquals(2, stage.inputFeatures)
        assertEquals(2, stage.outputFeatures)
        assertEquals(3, stage.kernelSize)
    }

    @Test fun honorsDisabledTemporalBiasWithoutRequiringItsKey() {
        val f = fixture(mapOf(
            (S5MegpoidSequenceOperatorFactory.TEMPORAL_WEIGHTS to 1) to FloatArray(8)
        ))
        val index = S5MegpoidSequenceOperatorTensorIndex.build(f.tree)
        val stage = index.buildTemporalProjection(1, 2, 2, 2, false, f.decoder)
        assertEquals(2, stage.kernelSize)
        assertNull(index.tensorOrNull(S5MegpoidSequenceOperatorFactory.TEMPORAL_BIAS, 1))
    }

    @Test fun transposesBankedSourceToNativeBankOutputInputLayout() {
        val f = fixture(mapOf(
            (S5MegpoidSequenceOperatorFactory.BANKED_LINEAR_WEIGHTS to 2) to floatArrayOf(1f,2f,3f,4f,5f,6f,7f,8f),
            (S5MegpoidSequenceOperatorFactory.BANKED_LINEAR_BIAS to 2) to floatArrayOf(0.25f, -0.25f)
        ))
        val stage = S5MegpoidSequenceOperatorTensorIndex.build(f.tree)
            .buildBankedLinearProjection(2, 2, 2, 2, true, f.decoder)
        assertEquals(listOf(1f,5f,3f,7f,2f,6f,4f,8f), stage.copyPackedWeights().toList())
        assertEquals(listOf(0.25f,-0.25f), stage.copyBias()?.toList())
    }

    @Test
    fun preservesTheNativeAlternateTransitionShapeMetadata() {
        val weightKey = S5MegpoidSequenceOperatorFactory.ALTERNATE_WEIGHTS to 0
        val biasKey = S5MegpoidSequenceOperatorFactory.ALTERNATE_BIAS to 0
        val f = fixture(
            tensors = mapOf(
                weightKey to FloatArray(32 * 32 * 3),
                biasKey to FloatArray(32)
            ),
            metadata = mapOf(
                weightKey to listOf(32, 32, 3, 1),
                biasKey to listOf(32)
            )
        )
        val pair = S5MegpoidSequenceOperatorTensorIndex.build(f.tree)
            .alternateTransitionPairOrNull(0)

        assertNotNull(pair)
        assertEquals(listOf(32, 32, 3, 1), pair?.weights?.descriptorMetadata)
        assertEquals(listOf(32), pair?.bias?.descriptorMetadata)
        assertEquals(32 * 32 * 3, pair?.weights?.elementCount)
    }

    @Test
    fun requiresAllThreeMegpoidAlternateTransitionPairsWithExactNativeShape() {
        val tensors = linkedMapOf<Pair<S5MegpoidSequenceOperatorFactory, Int>, FloatArray>()
        val metadata = linkedMapOf<Pair<S5MegpoidSequenceOperatorFactory, Int>, List<Int>>()
        for (index in 0..2) {
            val weightKey = S5MegpoidSequenceOperatorFactory.ALTERNATE_WEIGHTS to index
            val biasKey = S5MegpoidSequenceOperatorFactory.ALTERNATE_BIAS to index
            tensors[weightKey] = FloatArray(32 * 32 * 3)
            tensors[biasKey] = FloatArray(32)
            metadata[weightKey] = listOf(32, 32, 3, 1)
            metadata[biasKey] = listOf(32)
        }
        val index = S5MegpoidSequenceOperatorTensorIndex.build(
            fixture(tensors, metadata).tree
        )

        assertEquals(setOf(0, 1, 2), index.availableAlternateTransitionIndices())
        val pairs = index.requireMegpoidV7AlternateTransitionSet()
        assertEquals(3, pairs.size)
        pairs.forEach { pair ->
            assertEquals(listOf(32, 32, 3, 1), pair.weights.descriptorMetadata)
            assertEquals(listOf(32), pair.bias.descriptorMetadata)
        }
    }

    @Test
    fun decodesAllThreeAlternateTransitionsWithoutReinterpretingTheirAxes() {
        val tensors = linkedMapOf<Pair<S5MegpoidSequenceOperatorFactory, Int>, FloatArray>()
        val metadata = linkedMapOf<Pair<S5MegpoidSequenceOperatorFactory, Int>, List<Int>>()
        for (index in 0..2) {
            val weightsKey = S5MegpoidSequenceOperatorFactory.ALTERNATE_WEIGHTS to index
            val biasKey = S5MegpoidSequenceOperatorFactory.ALTERNATE_BIAS to index
            tensors[weightsKey] = FloatArray(32 * 32 * 3) { index + it / 1000f }
            tensors[biasKey] = FloatArray(32) { -index - it / 10f }
            metadata[weightsKey] = listOf(32, 32, 3, 1)
            metadata[biasKey] = listOf(32)
        }
        val fixture = fixture(tensors, metadata)
        val prepared = S5MegpoidSequenceOperatorTensorIndex.build(fixture.tree)
            .decodeMegpoidV7AlternateTransitionSet(fixture.decoder)

        assertEquals(3, prepared.size)
        prepared.forEachIndexed { index, transition ->
            assertEquals(index, transition.sequenceIndex)
            assertEquals(listOf(32, 32, 3, 1), transition.weightMetadata)
            assertEquals(listOf(32), transition.biasMetadata)
            assertEquals(32 * 32 * 3, transition.copyWeights().size)
            assertEquals(32, transition.copyBias().size)
            assertEquals(index.toFloat(), transition.copyWeights()[0], 0f)
            assertEquals(-index.toFloat(), transition.copyBias()[0], 0f)
        }
    }

    @Test
    fun buildsTheAlternateTemporalProjectionFromTheNativeDescriptorShape() {
        val weightKey = S5MegpoidSequenceOperatorFactory.ALTERNATE_WEIGHTS to 1
        val biasKey = S5MegpoidSequenceOperatorFactory.ALTERNATE_BIAS to 1
        val weights = FloatArray(32 * 32 * 3) { it / 1000f }
        val bias = FloatArray(32) { it / 10f }
        val f = fixture(
            tensors = mapOf(weightKey to weights, biasKey to bias),
            metadata = mapOf(
                weightKey to listOf(32, 32, 3, 1),
                biasKey to listOf(32)
            )
        )

        val stage = S5MegpoidSequenceOperatorTensorIndex.build(f.tree)
            .buildMegpoidV7AlternateTemporalProjection(1, tensorDecoder = f.decoder)

        assertEquals(32, stage.inputFeatures)
        assertEquals(32, stage.outputFeatures)
        assertEquals(3, stage.kernelSize)
        assertEquals(weights.toList(), stage.copyWeights().toList())
        assertEquals(bias.toList(), stage.copyBias().toList())
    }

    @Test
    fun rejectsAlternateTransitionPreparationWhenTheChannelDescriptorDiffers() {
        val weightKey = S5MegpoidSequenceOperatorFactory.ALTERNATE_WEIGHTS to 0
        val biasKey = S5MegpoidSequenceOperatorFactory.ALTERNATE_BIAS to 0
        val f = fixture(
            tensors = mapOf(
                weightKey to FloatArray(32 * 32 * 3),
                biasKey to FloatArray(32)
            ),
            metadata = mapOf(
                weightKey to listOf(32, 32, 3, 1),
                biasKey to listOf(32)
            )
        )
        val index = S5MegpoidSequenceOperatorTensorIndex.build(f.tree)

        assertThrows(IllegalArgumentException::class.java) {
            index.buildMegpoidV7AlternateTemporalProjection(0, channels = 16, tensorDecoder = f.decoder)
        }
    }

    @Test
    fun rejectsAnIncompleteMegpoidAlternateTransitionSet() {
        val tensors = mapOf(
            (S5MegpoidSequenceOperatorFactory.ALTERNATE_WEIGHTS to 0) to FloatArray(32 * 32 * 3),
            (S5MegpoidSequenceOperatorFactory.ALTERNATE_BIAS to 0) to FloatArray(32)
        )
        val metadata = mapOf(
            (S5MegpoidSequenceOperatorFactory.ALTERNATE_WEIGHTS to 0) to listOf(32, 32, 3, 1),
            (S5MegpoidSequenceOperatorFactory.ALTERNATE_BIAS to 0) to listOf(32)
        )
        val index = S5MegpoidSequenceOperatorTensorIndex.build(
            fixture(tensors, metadata).tree
        )
        assertThrows(IllegalArgumentException::class.java) {
            index.requireMegpoidV7AlternateTransitionSet()
        }
    }

    @Test
    fun validatesTheCompleteMegpoidV7AlternateTransitionTensorInventory() {
        val tensors = linkedMapOf<Pair<S5MegpoidSequenceOperatorFactory, Int>, FloatArray>()
        val metadata = linkedMapOf<Pair<S5MegpoidSequenceOperatorFactory, Int>, List<Int>>()
        for (index in 0..2) {
            val temporalWeights = S5MegpoidSequenceOperatorFactory.TEMPORAL_WEIGHTS to index
            val temporalBias = S5MegpoidSequenceOperatorFactory.TEMPORAL_BIAS to index
            val alternateWeights = S5MegpoidSequenceOperatorFactory.ALTERNATE_WEIGHTS to index
            val alternateBias = S5MegpoidSequenceOperatorFactory.ALTERNATE_BIAS to index
            tensors[temporalWeights] = FloatArray(32 * 32 * 3)
            tensors[temporalBias] = FloatArray(32)
            tensors[alternateWeights] = FloatArray(32 * 32 * 3)
            tensors[alternateBias] = FloatArray(32)
            metadata[temporalWeights] = listOf(32, 32, 3, 1)
            metadata[temporalBias] = listOf(32)
            metadata[alternateWeights] = listOf(32, 32, 3, 1)
            metadata[alternateBias] = listOf(32)
        }

        val fixture = fixture(tensors, metadata)
        val inventory = S5MegpoidSequenceOperatorTensorIndex.build(fixture.tree)
            .requireMegpoidV7AlternateSequenceTransitionInventory()

        assertEquals(32, inventory.channels)
        assertEquals(3, inventory.kernelWidth)
        assertEquals(listOf(0, 1, 2), inventory.transitions.map { it.sequenceIndex })
        inventory.transitions.forEach { transition ->
            assertEquals(32 * 32 * 3, transition.temporalWeights.elementCount)
            assertEquals(32, transition.temporalBias.elementCount)
            assertEquals(32 * 32 * 3, transition.alternateWeights.elementCount)
            assertEquals(32, transition.alternateBias.elementCount)
            assertEquals(listOf(32, 32, 3, 1), transition.temporalWeights.descriptorMetadata)
            assertEquals(listOf(32, 32, 3, 1), transition.alternateWeights.descriptorMetadata)
        }
    }

    @Test
    fun rejectsIncompleteOrBankedMegpoidV7TransitionInventories() {
        val temporalWeights = S5MegpoidSequenceOperatorFactory.TEMPORAL_WEIGHTS to 0
        val temporalBias = S5MegpoidSequenceOperatorFactory.TEMPORAL_BIAS to 0
        val alternateWeights = S5MegpoidSequenceOperatorFactory.ALTERNATE_WEIGHTS to 0
        val alternateBias = S5MegpoidSequenceOperatorFactory.ALTERNATE_BIAS to 0
        val incomplete = fixture(
            tensors = mapOf(
                temporalWeights to FloatArray(32 * 32 * 3),
                temporalBias to FloatArray(32),
                alternateWeights to FloatArray(32 * 32 * 3),
                alternateBias to FloatArray(32)
            ),
            metadata = mapOf(
                temporalWeights to listOf(32, 32, 3, 1),
                temporalBias to listOf(32),
                alternateWeights to listOf(32, 32, 3, 1),
                alternateBias to listOf(32)
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidSequenceOperatorTensorIndex.build(incomplete.tree)
                .requireMegpoidV7AlternateSequenceTransitionInventory()
        }

        val completeTensors = linkedMapOf<Pair<S5MegpoidSequenceOperatorFactory, Int>, FloatArray>()
        val completeMetadata = linkedMapOf<Pair<S5MegpoidSequenceOperatorFactory, Int>, List<Int>>()
        for (index in 0..2) {
            val tw = S5MegpoidSequenceOperatorFactory.TEMPORAL_WEIGHTS to index
            val tb = S5MegpoidSequenceOperatorFactory.TEMPORAL_BIAS to index
            val aw = S5MegpoidSequenceOperatorFactory.ALTERNATE_WEIGHTS to index
            val ab = S5MegpoidSequenceOperatorFactory.ALTERNATE_BIAS to index
            completeTensors[tw] = FloatArray(32 * 32 * 3)
            completeTensors[tb] = FloatArray(32)
            completeTensors[aw] = FloatArray(32 * 32 * 3)
            completeTensors[ab] = FloatArray(32)
            completeMetadata[tw] = listOf(32, 32, 3, 1)
            completeMetadata[tb] = listOf(32)
            completeMetadata[aw] = listOf(32, 32, 3, 1)
            completeMetadata[ab] = listOf(32)
        }
        val bankedWeights = S5MegpoidSequenceOperatorFactory.BANKED_LINEAR_WEIGHTS to 0
        completeTensors[bankedWeights] = FloatArray(32 * 32 * 3)
        val bankedFixture = fixture(completeTensors, completeMetadata)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidSequenceOperatorTensorIndex.build(bankedFixture.tree)
                .requireMegpoidV7AlternateSequenceTransitionInventory()
        }
    }

    @Test
    fun rejectsSequenceTensorMetadataThatDoesNotMatchItsPayload() {
        val weightKey = S5MegpoidSequenceOperatorFactory.ALTERNATE_WEIGHTS to 0
        val f = fixture(
            tensors = mapOf(weightKey to FloatArray(32 * 32 * 3)),
            metadata = mapOf(weightKey to listOf(32, 32, 2, 1))
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidSequenceOperatorTensorIndex.build(f.tree)
        }
    }

    @Test fun keepsAlternateTransitionSeparateFromStandardBankedProjection() {
        val f = fixture(mapOf(
            (S5MegpoidSequenceOperatorFactory.ALTERNATE_WEIGHTS to 0) to floatArrayOf(1f,2f),
            (S5MegpoidSequenceOperatorFactory.ALTERNATE_BIAS to 0) to floatArrayOf(0.1f)
        ))
        val pair = S5MegpoidSequenceOperatorTensorIndex.build(f.tree).alternateTransitionPairOrNull(0)
        assertNotNull(pair)
        assertEquals(S5MegpoidSequenceOperatorFactory.ALTERNATE_WEIGHTS, pair?.weights?.factoryKey?.factory)
        assertEquals(S5MegpoidSequenceOperatorFactory.ALTERNATE_BIAS, pair?.bias?.factoryKey?.factory)
    }

    @Test fun rejectsIncorrectTemporalAndBankedShapes() {
        val f = fixture(mapOf(
            (S5MegpoidSequenceOperatorFactory.TEMPORAL_WEIGHTS to 0) to FloatArray(10),
            (S5MegpoidSequenceOperatorFactory.BANKED_LINEAR_WEIGHTS to 0) to FloatArray(7)
        ))
        val index = S5MegpoidSequenceOperatorTensorIndex.build(f.tree)
        assertThrows(IllegalArgumentException::class.java) {
            index.buildTemporalProjection(0, 2, 2, 3, false, f.decoder)
        }
        assertThrows(IllegalArgumentException::class.java) {
            index.buildBankedLinearProjection(0, 2, 2, 2, false, f.decoder)
        }
    }

    @Test fun rejectsDuplicateKeysAndMissingRequiredWeights() {
        val key = S5MegpoidSequenceOperatorFactoryKeys.lookupKey(S5MegpoidSequenceOperatorFactory.TEMPORAL_WEIGHTS, 0)
        val encoded = "*F32" + Base64.getEncoder().encodeToString(ByteArray(16))
        val dup = S5ModelObjectTree.parseUtf8(
            "{\"left\":{\"" + key + "\":\"" + encoded + "\"},\"right\":{\"" + key + "\":\"" + encoded + "\"}}"
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidSequenceOperatorTensorIndex.build(dup)
        }
        val empty = fixture(emptyMap())
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidSequenceOperatorTensorIndex.build(empty.tree).buildTemporalProjection(0,2,2,3,false,empty.decoder)
        }
    }
}
