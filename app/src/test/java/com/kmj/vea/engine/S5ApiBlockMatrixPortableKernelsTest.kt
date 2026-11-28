package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiBlockMatrixPortableKernelsTest {
    @Test
    fun float32Vtable28OverwritesAndVtable30Accumulates() {
        val matrix = S5ApiBlockMatrix32(rowCount = 97, columnCount = 2)
        matrix.setValue(0, 0, 1f)
        matrix.setValue(0, 1, 2f)
        matrix.setValue(96, 0, 4f)
        matrix.setValue(96, 1, 5f)
        val context = S5ApiBlockMatrixPortableKernels.float32Context()

        val overwrite = FloatArray(128) { 9f }
        matrix.dispatch(
            input = floatArrayOf(3f, 4f),
            output = overwrite,
            slot = S5ApiBlockMatrixVtableSlot.OFFSET_28,
            kernelContext = context
        )
        assertEquals(11f, overwrite[0], 0f)
        assertEquals(32f, overwrite[96], 0f)
        assertEquals(0f, overwrite[127], 0f)

        val accumulate = FloatArray(128) { 2f }
        matrix.dispatch(
            input = floatArrayOf(3f, 4f),
            output = accumulate,
            slot = S5ApiBlockMatrixVtableSlot.OFFSET_30,
            kernelContext = context
        )
        assertEquals(13f, accumulate[0], 0f)
        assertEquals(34f, accumulate[96], 0f)
        assertEquals(2f, accumulate[127], 0f)
    }

    @Test
    fun dispatchesFullBlocksAndPaddedTailThroughPortableFloat32Kernel() {
        val matrix = S5ApiBlockMatrix32(rowCount = 193, columnCount = 2)
        for (row in 0 until 193) {
            matrix.setValue(row, 0, 1f)
            matrix.setValue(row, 1, 2f)
        }
        val output = FloatArray(224)
        matrix.dispatch(
            input = floatArrayOf(2f, 3f),
            output = output,
            slot = S5ApiBlockMatrixVtableSlot.OFFSET_28,
            kernelContext = S5ApiBlockMatrixPortableKernels.float32Context()
        )
        assertTrue(output.take(193).all { it == 8f })
        assertTrue(output.drop(193).all { it == 0f })
    }

    @Test
    fun float32BlockMatrixAdaptsToFrameVectorOperatorAndDropsPaddedRows() {
        val matrix = S5ApiBlockMatrix32(rowCount = 3, columnCount = 2)
        matrix.setValue(0, 0, 1f)
        matrix.setValue(0, 1, 2f)
        matrix.setValue(1, 0, 3f)
        matrix.setValue(1, 1, 4f)
        matrix.setValue(2, 0, -1f)
        matrix.setValue(2, 1, 0.5f)

        val operator = S5ApiFrameBlockMatrix32VectorOperator(
            matrix = matrix,
            vtableSlot = S5ApiBlockMatrixVtableSlot.OFFSET_30
        )
        assertEquals(2, operator.inputFeatures)
        assertEquals(3, operator.outputFeatures)
        assertEquals(
            listOf(8f, 18f, -0.5f),
            operator.project(floatArrayOf(2f, 3f)).toList()
        )
    }

    @Test
    fun float16BlockMatrixAdaptsToFrameVectorOperator() {
        val matrix = S5ApiBlockMatrix16(rowCount = 2, columnCount = 2)
        matrix.setRawBits(0, 0, 0x3c00.toShort()) // 1
        matrix.setRawBits(0, 1, 0x4000.toShort()) // 2
        matrix.setRawBits(1, 0, 0x4200.toShort()) // 3
        matrix.setRawBits(1, 1, 0x4400.toShort()) // 4

        val operator = S5ApiFrameBlockMatrix16VectorOperator(
            matrix = matrix,
            vtableSlot = S5ApiBlockMatrixVtableSlot.OFFSET_28
        )
        assertEquals(listOf(8f, 18f), operator.project(floatArrayOf(2f, 3f)).toList())
    }

    @Test
    fun vectorOperatorRejectsWrongInputWidth() {
        val matrix = S5ApiBlockMatrix32(rowCount = 1, columnCount = 2)
        val operator = S5ApiFrameBlockMatrix32VectorOperator(
            matrix = matrix,
            vtableSlot = S5ApiBlockMatrixVtableSlot.OFFSET_28
        )
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            operator.project(floatArrayOf(1f))
        }
    }

    @Test
    fun blockMatrix32AdapterAddsProjectionToExistingFrameStageScratch() {
        val matrix = S5ApiBlockMatrix32(rowCount = 4, columnCount = 2)
        for (row in 0 until 4) {
            matrix.setValue(row, 0, (row + 1).toFloat())
            matrix.setValue(row, 1, (row + 2).toFloat())
        }
        val vectorOperator = S5ApiFrameBlockMatrix32VectorOperator(
            matrix,
            S5ApiBlockMatrixVtableSlot.OFFSET_30
        )
        val adapter = S5ApiFrameBlockMatrixStageAdapters.inner(vectorOperator)
        val scratch = FloatArray(4) { 10f }

        adapter.applyToScratch(floatArrayOf(2f, 3f), scratch)

        assertTrue(scratch.contentEquals(floatArrayOf(18f, 23f, 28f, 33f)))
    }

    @Test
    fun blockMatrix32IntermediateAdapterAddsIntoSameScratchContract() {
        val matrix = S5ApiBlockMatrix32(rowCount = 4, columnCount = 2)
        for (row in 0 until 4) {
            matrix.setValue(row, 0, (row + 1).toFloat())
            matrix.setValue(row, 1, (row + 2).toFloat())
        }
        val vectorOperator = S5ApiFrameBlockMatrix32VectorOperator(
            matrix,
            S5ApiBlockMatrixVtableSlot.OFFSET_30
        )
        val adapter = S5ApiFrameBlockMatrixStageAdapters.intermediate(vectorOperator)
        val scratch = FloatArray(4)

        adapter.applyToScratch(floatArrayOf(1f, 2f), scratch)

        assertTrue(scratch.contentEquals(floatArrayOf(5f, 8f, 11f, 14f)))
    }

    @Test
    fun blockMatrixStageAdaptersRejectIncompleteScratchWidth() {
        val matrix = S5ApiBlockMatrix32(rowCount = 3, columnCount = 2)
        val vectorOperator = S5ApiFrameBlockMatrix32VectorOperator(
            matrix,
            S5ApiBlockMatrixVtableSlot.OFFSET_30
        )
        val inner = S5ApiFrameBlockMatrixStageAdapters.inner(vectorOperator)
        val intermediate = S5ApiFrameBlockMatrixStageAdapters.intermediate(vectorOperator)

        assertThrows(IllegalArgumentException::class.java) {
            inner.applyToScratch(floatArrayOf(1f, 2f), FloatArray(4))
        }
        assertThrows(IllegalArgumentException::class.java) {
            intermediate.applyToScratch(floatArrayOf(1f, 2f), FloatArray(4))
        }
    }

    @Test
    fun binary16ConversionMatchesNormalSubnormalSignedAndSpecialValues() {
        assertEquals(1f, S5ApiIeee754Half.toFloat(0x3c00.toShort()), 0f)
        assertEquals(-2f, S5ApiIeee754Half.toFloat(0xc000.toShort()), 0f)
        assertEquals(65504f, S5ApiIeee754Half.toFloat(0x7bff.toShort()), 0f)
        assertEquals(5.9604645e-8f, S5ApiIeee754Half.toFloat(0x0001.toShort()), 0f)
        assertEquals(0f, S5ApiIeee754Half.toFloat(0x0000.toShort()), 0f)
        assertEquals(-0.0f, S5ApiIeee754Half.toFloat(0x8000.toShort()), 0f)
        assertTrue(S5ApiIeee754Half.toFloat(0x7c00.toShort()).isInfinite())
        assertTrue(S5ApiIeee754Half.toFloat(0x7e00.toShort()).isNaN())
    }

    @Test
    fun float16Vtable28OverwritesAndVtable30Accumulates() {
        val matrix = S5ApiBlockMatrix16(rowCount = 97, columnCount = 2)
        matrix.setRawBits(0, 0, 0x3c00.toShort()) // 1.0
        matrix.setRawBits(0, 1, 0x4000.toShort()) // 2.0
        matrix.setRawBits(96, 0, 0x4400.toShort()) // 4.0
        matrix.setRawBits(96, 1, 0x4500.toShort()) // 5.0
        val context = S5ApiBlockMatrixPortableKernels.float16Context()

        val overwrite = FloatArray(128) { -10f }
        matrix.dispatch(
            input = floatArrayOf(3f, 4f),
            output = overwrite,
            slot = S5ApiBlockMatrixVtableSlot.OFFSET_28,
            kernelContext = context
        )
        assertEquals(11f, overwrite[0], 0f)
        assertEquals(32f, overwrite[96], 0f)

        val accumulate = FloatArray(128) { 1f }
        matrix.dispatch(
            input = floatArrayOf(3f, 4f),
            output = accumulate,
            slot = S5ApiBlockMatrixVtableSlot.OFFSET_30,
            kernelContext = context
        )
        assertEquals(12f, accumulate[0], 0f)
        assertEquals(33f, accumulate[96], 0f)
    }
}
