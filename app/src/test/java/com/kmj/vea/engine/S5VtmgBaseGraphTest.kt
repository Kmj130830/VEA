package com.kmj.vea.engine

import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5VtmgBaseGraphTest {
    @Test
    fun catalogMapsEveryLayerWeightAndBiasToVtmgKeys() {
        val expectedNames = listOf(
            "pre1", "pre2", "conv1", "cond1", "conv2",
            "cond2", "conv3", "cond3", "linear"
        )
        assertEquals(expectedNames, S5VtmgGraphTensorCatalog.layers.map { it.layerName })
        assertEquals(18, S5VtmgGraphTensorCatalog.expectedTensorKeys.size)

        val pre1 = S5VtmgGraphTensorCatalog.layers.first()
        assertEquals("f8b15a70e9fe50b828e5803435580c63", pre1.weightKey)
        assertEquals("e0b8e91e6062dd010960e012a5410dfc", pre1.biasKey)
        assertEquals(32, pre1.weightRowCount)
        assertEquals(82, pre1.weightColumnCount)
        assertEquals(1, pre1.weightMatrixCount)

        val conv1 = S5VtmgGraphTensorCatalog.layers.single { it.layerName == "conv1" }
        assertEquals(64, conv1.weightRowCount)
        assertEquals(32, conv1.weightColumnCount)
        assertEquals(3, conv1.weightMatrixCount)
        val cond1 = S5VtmgGraphTensorCatalog.layers.single { it.layerName == "cond1" }
        assertEquals(64, cond1.weightRowCount)
        assertEquals(26, cond1.weightColumnCount)
        assertEquals(1, cond1.weightMatrixCount)
        val linear = S5VtmgGraphTensorCatalog.layers.single { it.layerName == "linear" }
        assertEquals(3, linear.weightRowCount)
        assertEquals(32, linear.weightColumnCount)
    }

    @Test
    fun decodesAllNineVtmgLayersAndChecksObservedElementCounts() {
        val objectKey = S5VtmgGraphTensorCatalog.BASE_GRAPH_OBJECT_KEY
        val fields = S5VtmgGraphTensorCatalog.layers.flatMap { spec ->
            listOf(
                "\"" + spec.weightKey + "\":\"*F32" + spec.layerName + "_weight\"",
                "\"" + spec.biasKey + "\":\"*F32" + spec.layerName + "_bias\""
            )
        }
        val json = "{\"" + objectKey + "\":{" + fields.joinToString(",") + "}}"
        val scan = S5ModelJsonScanner.scanForObjectKeys(
            StringReader(json),
            setOf(objectKey)
        )

        assertEquals(setOf(objectKey), scan.matchedObjectKeys)
        val graph = S5VtmgGraphTensorCatalog.decode(
            scan = scan,
            decodeFloatArray = { encoded ->
                val suffix = encoded.removePrefix("*F32")
                val spec = S5VtmgGraphTensorCatalog.layers.single { layer ->
                    suffix == layer.layerName + "_weight" ||
                        suffix == layer.layerName + "_bias"
                }
                if (suffix.endsWith("_weight")) {
                    FloatArray(spec.weightElementCount) { it.toFloat() }
                } else {
                    FloatArray(spec.biasElementCount) { -it.toFloat() }
                }
            }
        )

        assertEquals(9, graph.layers.size)
        assertEquals(27619L, graph.totalFloatCount)
        assertEquals(2624, graph.requireLayer("pre1").weight.size)
        assertEquals(32, graph.requireLayer("pre1").bias.size)
        assertEquals(6144, graph.requireLayer("conv1").weight.size)
        assertEquals(1664, graph.requireLayer("cond3").weight.size)
        assertEquals(96, graph.requireLayer("linear").weight.size)
        assertEquals(3, graph.requireLayer("linear").bias.size)
    }

    @Test
    fun splitsInterleavedKernelAxisIntoEightAlignedColumnMajorMatrices() {
        val spec = S5VtmgGraphTensorSpec(
            layerName = "tiny-conv",
            weightRowCount = 2,
            weightColumnCount = 3,
            weightMatrixCount = 2
        )
        // Native source order is [row][column][matrix]:
        // row0 = (1,10), (2,20), (3,30); row1 = (4,40), (5,50), (6,60).
        val weights = floatArrayOf(
            1f, 10f, 2f, 20f, 3f, 30f,
            4f, 40f, 5f, 50f, 6f, 60f
        )
        val layer = S5VtmgGraphLayerWeights(
            spec = spec,
            weight = weights,
            bias = floatArrayOf(101f, 202f)
        )

        val matrices = layer.materializeWeightMatrices()
        assertEquals(2, matrices.size)
        for (matrix in matrices) {
            assertEquals(2, matrix.rowCount)
            assertEquals(3, matrix.columnCount)
            assertEquals(8, matrix.rowStrideElements)
            assertEquals(24, matrix.copyStorage().size)
        }

        assertEquals(1f, matrices[0].valueAt(0, 0), 0f)
        assertEquals(2f, matrices[0].valueAt(0, 1), 0f)
        assertEquals(3f, matrices[0].valueAt(0, 2), 0f)
        assertEquals(4f, matrices[0].valueAt(1, 0), 0f)
        assertEquals(5f, matrices[0].valueAt(1, 1), 0f)
        assertEquals(6f, matrices[0].valueAt(1, 2), 0f)
        assertArrayEquals(
            floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f),
            matrices[0].copyRowMajorValues(),
            0f
        )

        assertEquals(10f, matrices[1].valueAt(0, 0), 0f)
        assertEquals(20f, matrices[1].valueAt(0, 1), 0f)
        assertEquals(30f, matrices[1].valueAt(0, 2), 0f)
        assertEquals(40f, matrices[1].valueAt(1, 0), 0f)
        assertEquals(50f, matrices[1].valueAt(1, 1), 0f)
        assertEquals(60f, matrices[1].valueAt(1, 2), 0f)
        assertArrayEquals(
            floatArrayOf(10f, 20f, 30f, 40f, 50f, 60f),
            matrices[1].copyRowMajorValues(),
            0f
        )

        val bias = layer.materializeBiasMatrix()
        assertEquals(2, bias.rowCount)
        assertEquals(1, bias.columnCount)
        assertEquals(8, bias.rowStrideElements)
        assertEquals(101f, bias.valueAt(0, 0), 0f)
        assertEquals(202f, bias.valueAt(1, 0), 0f)
    }

    @Test
    fun rejectsMatrixElementCountsThatDoNotMatchNativeGeometry() {
        assertThrows(IllegalArgumentException::class.java) {
            S5VtmgGraphTensorSpec(
                layerName = "bad",
                weightRowCount = 2,
                weightColumnCount = 3,
                weightMatrixCount = 2,
                biasElementCount = 1
            )
        }
    }

    @Test
    fun rejectsMissingBaseGraphObject() {
        val scan = S5ModelJsonScanner.scanForObjectKeys(
            StringReader("{\"other\":{\"value\":1}}"),
            setOf(S5VtmgGraphTensorCatalog.BASE_GRAPH_OBJECT_KEY)
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5VtmgGraphTensorCatalog.decode(
                scan,
                decodeFloatArray = { floatArrayOf() }
            )
        }
    }

    @Test
    fun rejectsMissingLayerTensor() {
        val objectKey = S5VtmgGraphTensorCatalog.BASE_GRAPH_OBJECT_KEY
        val first = S5VtmgGraphTensorCatalog.layers.first()
        val json = "{\"" + objectKey + "\":{\"" + first.weightKey + "\":\"*F32pre1_weight\"}}"
        val scan = S5ModelJsonScanner.scanForObjectKeys(
            StringReader(json),
            setOf(objectKey)
        )
        assertThrows(IllegalArgumentException::class.java) {
            S5VtmgGraphTensorCatalog.decode(
                scan,
                decodeFloatArray = { FloatArray(2624) }
            )
        }
    }
}
