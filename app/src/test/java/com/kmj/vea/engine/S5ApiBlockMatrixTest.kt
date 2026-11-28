package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiBlockMatrixTest {
    @Test
    fun roundsNativeTailWidthsTo32_64Or96Rows() {
        val tail32 = S5ApiBlockMatrixLayout.fromNativeDimensions(97, 3)
        assertEquals(2, tail32.blockCount)
        assertEquals(96, tail32.lastBlockBaseRow)
        assertEquals(32, tail32.lastBlockWidth)
        assertEquals(384, tail32.allocatedElements)

        val tail64 = S5ApiBlockMatrixLayout.fromNativeDimensions(129, 3)
        assertEquals(2, tail64.blockCount)
        assertEquals(64, tail64.lastBlockWidth)
        assertEquals(480, tail64.allocatedElements)

        val tail96 = S5ApiBlockMatrixLayout.fromNativeDimensions(161, 3)
        assertEquals(2, tail96.blockCount)
        assertEquals(96, tail96.lastBlockWidth)
        assertEquals(576, tail96.allocatedElements)
    }

    @Test
    fun exactMultiplesOf96KeepAFullWidthFinalBlock() {
        val one = S5ApiBlockMatrixLayout.fromNativeDimensions(96, 2)
        assertEquals(1, one.blockCount)
        assertEquals(96, one.lastBlockWidth)
        assertEquals(192, one.allocatedElements)

        val two = S5ApiBlockMatrixLayout.fromNativeDimensions(192, 2)
        assertEquals(2, two.blockCount)
        assertEquals(96, two.lastBlockBaseRow)
        assertEquals(96, two.lastBlockWidth)
        assertEquals(384, two.allocatedElements)
    }

    @Test
    fun computesNativeBlockColumnOffsetsForPartialFinalBlock() {
        val layout = S5ApiBlockMatrixLayout.fromNativeDimensions(129, 2)
        assertEquals(0, layout.elementOffset(0, 0))
        assertEquals(96, layout.elementOffset(0, 1))
        assertEquals(95, layout.elementOffset(95, 0))
        assertEquals(191, layout.elementOffset(95, 1))
        assertEquals(192, layout.elementOffset(96, 0))
        assertEquals(256, layout.elementOffset(96, 1))
        assertEquals(224, layout.elementOffset(128, 0))
        assertEquals(288, layout.elementOffset(128, 1))
    }

    @Test
    fun storesFloat32ValuesInNativeBlockedOrderAndAppliesExplicitMapper() {
        val matrix = S5ApiBlockMatrix32(rowCount = 97, columnCount = 2)
        matrix.setValue(0, 0, 1.25f)
        matrix.setValue(95, 1, 2.5f)
        matrix.setMappedValue(
            rowIndex = 96,
            columnIndex = 1,
            value = 4f,
            mapper = S5ApiBlockMatrixFloat32Mapper { it * 0.5f }
        )

        assertEquals(1.25f, matrix.valueAt(0, 0), 0f)
        assertEquals(2.5f, matrix.valueAt(95, 1), 0f)
        assertEquals(2f, matrix.valueAt(96, 1), 0f)
        val storage = matrix.copyStorage()
        assertEquals(1.25f, storage[0], 0f)
        assertEquals(2.5f, storage[191], 0f)
        assertEquals(2f, storage[224], 0f)
    }

    @Test
    fun storesRaw16BitsAndRequiresAnExplicitFloatEncoder() {
        val matrix = S5ApiBlockMatrix16(rowCount = 97, columnCount = 2)
        matrix.setRawBits(96, 1, 0x3555.toShort())
        matrix.setMappedValue(
            rowIndex = 0,
            columnIndex = 1,
            value = 3.5f,
            encoder = S5ApiBlockMatrixFloat16Encoder { value ->
                (value * 16f).toInt().toShort()
            }
        )

        assertEquals(0x3555.toShort(), matrix.rawBitsAt(96, 1))
        assertEquals(56.toShort(), matrix.rawBitsAt(0, 1))
        assertEquals(0x3555.toShort(), matrix.copyStorage()[224])
    }

    @Test
    fun dispatchesFloat32FullBlocksAndFinalTailUsingSelectedVtableContext() {
        val matrix = S5ApiBlockMatrix32(rowCount = 193, columnCount = 2)
        matrix.setValue(0, 0, 1f)
        matrix.setValue(0, 1, 2f)
        matrix.setValue(96, 0, 2f)
        matrix.setValue(96, 1, 3f)
        matrix.setValue(192, 0, 4f)
        matrix.setValue(192, 1, 5f)

        val slot28Calls = mutableListOf<Pair<Int, Int>>()
        val slot30Calls = mutableListOf<Pair<Int, Int>>()
        fun kernel(
            calls: MutableList<Pair<Int, Int>>
        ) = S5ApiBlockMatrixFloat32Kernel { invocation ->
            calls += invocation.weightElementOffset to invocation.outputRows
            for (row in 0 until invocation.outputRows) {
                var sum = 0f
                for (column in 0 until invocation.inputFeatures) {
                    sum += invocation.weightStorage[
                        invocation.weightElementOffset +
                            column * invocation.outputRows + row
                    ] * invocation.input[column]
                }
                invocation.output[invocation.outputElementOffset + row] = sum
            }
        }
        val context = S5ApiBlockMatrix32KernelContext(
            vtable28 = S5ApiBlockMatrixFloat32KernelSet(
                rows96 = kernel(slot28Calls),
                tail32 = kernel(slot28Calls),
                tail64 = kernel(slot28Calls)
            ),
            vtable30 = S5ApiBlockMatrixFloat32KernelSet(
                rows96 = kernel(slot30Calls),
                tail32 = kernel(slot30Calls),
                tail64 = kernel(slot30Calls)
            )
        )
        val output = FloatArray(224)
        matrix.dispatch(
            input = floatArrayOf(3f, 4f),
            output = output,
            slot = S5ApiBlockMatrixVtableSlot.OFFSET_30,
            kernelContext = context
        )

        assertEquals(0, slot28Calls.size)
        assertEquals(listOf(0 to 96, 192 to 96, 384 to 32), slot30Calls)
        assertEquals(11f, output[0], 0f)
        assertEquals(18f, output[96], 0f)
        assertEquals(32f, output[192], 0f)
    }

    @Test
    fun reusesRows96KernelForExact96RowFinalBlock() {
        val matrix = S5ApiBlockMatrix32(rowCount = 192, columnCount = 1)
        val calls = mutableListOf<Int>()
        val full = S5ApiBlockMatrixFloat32Kernel { invocation ->
            calls += invocation.outputRows
            for (row in 0 until invocation.outputRows) {
                invocation.output[invocation.outputElementOffset + row] =
                    invocation.weightStorage[invocation.weightElementOffset + row] *
                        invocation.input[0]
            }
        }
        val unused = S5ApiBlockMatrixFloat32Kernel { error("Unexpected tail function") }
        val context = S5ApiBlockMatrix32KernelContext(
            vtable28 = S5ApiBlockMatrixFloat32KernelSet(full, unused, unused),
            vtable30 = S5ApiBlockMatrixFloat32KernelSet(full, unused, unused)
        )
        val output = FloatArray(192)
        matrix.dispatch(floatArrayOf(2f), output, S5ApiBlockMatrixVtableSlot.OFFSET_28, context)
        assertEquals(listOf(96, 96), calls)
    }

    @Test
    fun dispatchesInt16WeightsThroughItsSeparateKernelContext() {
        val matrix = S5ApiBlockMatrix16(rowCount = 97, columnCount = 1)
        matrix.setRawBits(0, 0, 2)
        matrix.setRawBits(96, 0, 3)
        var slot28 = 0
        var slot30 = 0
        val direct = S5ApiBlockMatrixFloat16Kernel { invocation ->
            slot28++
            invocation.output[invocation.outputElementOffset] =
                invocation.weightStorage[invocation.weightElementOffset].toFloat() *
                    invocation.input[0]
        }
        val mapped = S5ApiBlockMatrixFloat16Kernel { invocation ->
            slot30++
            invocation.output[invocation.outputElementOffset] =
                invocation.weightStorage[invocation.weightElementOffset].toFloat() *
                    invocation.input[0]
        }
        val context = S5ApiBlockMatrix16KernelContext(
            vtable28 = S5ApiBlockMatrixFloat16KernelSet(direct, direct, direct),
            vtable30 = S5ApiBlockMatrixFloat16KernelSet(mapped, mapped, mapped)
        )
        val output = FloatArray(128)
        matrix.dispatch(floatArrayOf(4f), output, S5ApiBlockMatrixVtableSlot.OFFSET_28, context)
        assertEquals(2, slot28)
        assertEquals(0, slot30)
        assertEquals(8f, output[0], 0f)
        assertEquals(12f, output[96], 0f)
    }

    @Test
    fun rejectsBlockMatrixDispatchShapeMismatchBeforeCallingKernel() {
        val matrix = S5ApiBlockMatrix32(rowCount = 8, columnCount = 2)
        var called = false
        val kernel = S5ApiBlockMatrixFloat32Kernel {
            called = true
        }
        val context = S5ApiBlockMatrix32KernelContext(
            vtable28 = S5ApiBlockMatrixFloat32KernelSet(kernel, kernel, kernel),
            vtable30 = S5ApiBlockMatrixFloat32KernelSet(kernel, kernel, kernel)
        )
        assertThrows(IllegalArgumentException::class.java) {
            matrix.dispatch(
                input = floatArrayOf(1f),
                output = FloatArray(8),
                slot = S5ApiBlockMatrixVtableSlot.OFFSET_28,
                kernelContext = context
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            matrix.dispatch(
                input = floatArrayOf(1f, 2f),
                output = FloatArray(31),
                slot = S5ApiBlockMatrixVtableSlot.OFFSET_28,
                kernelContext = context
            )
        }
        assertFalse(called)
    }

    @Test
    fun requiresOutputCapacityForThePaddedFinalBlock() {
        val matrix = S5ApiBlockMatrix32(rowCount = 97, columnCount = 1)
        val kernel = S5ApiBlockMatrixFloat32Kernel { }
        val context = S5ApiBlockMatrix32KernelContext(
            vtable28 = S5ApiBlockMatrixFloat32KernelSet(kernel, kernel, kernel),
            vtable30 = S5ApiBlockMatrixFloat32KernelSet(kernel, kernel, kernel)
        )
        assertThrows(IllegalArgumentException::class.java) {
            matrix.dispatch(
                input = floatArrayOf(1f),
                output = FloatArray(97),
                slot = S5ApiBlockMatrixVtableSlot.OFFSET_28,
                kernelContext = context
            )
        }
    }

    @Test
    fun rejectsInvalidDimensionsIndicesAndNonFiniteValues() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixLayout.fromNativeDimensions(0, 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixLayout.fromNativeDimensions(2, 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiBlockMatrixLayout.fromNativeDimensions(Int.MAX_VALUE, 2)
        }

        val matrix = S5ApiBlockMatrix32(rowCount = 2, columnCount = 2)
        assertThrows(IllegalArgumentException::class.java) {
            matrix.setValue(2, 0, 1f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            matrix.setValue(0, -1, 1f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            matrix.setValue(0, 0, Float.NaN)
        }
    }
}
