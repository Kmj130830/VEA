package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeRealSpectrumSplitJoinTest {
    private fun identityCore(
        onCall: (FloatArray, S5MegpoidNativeFftDirection) -> Unit = { _, _ -> }
    ) = S5MegpoidNativeComplexDirectionKernel { work, fftSize, direction, _, _ ->
        require(work.size >= fftSize)
        onCall(work, direction)
    }

    private fun schedule() = intArrayOf(2, 2)
    private fun coefficients() = floatArrayOf(0f, 0f, 0f, 0.75f)

    @Test
    fun positiveDirectionRunsComplexCoreThenRecombinesPairedBinsAndDcNyquist() {
        val work = FloatArray(10) { (it + 1).toFloat() }
        var coreCalls = 0

        S5MegpoidNativeRealSpectrumSplitJoin.transformInPlace(
            work = work,
            fftSize = 8,
            direction = S5MegpoidNativeFftDirection.POSITIVE,
            integerSchedule = schedule(),
            floatCoefficients = coefficients(),
            complexKernel = identityCore { _, direction ->
                assertEquals(S5MegpoidNativeFftDirection.POSITIVE, direction)
                coreCalls++
            }
        )

        assertEquals(1, coreCalls)
        assertArrayEquals(
            floatArrayOf(3f, -1f, 11f, 10f, 5f, 6f, -1f, 14f, 9f, 10f),
            work,
            0f
        )
    }

    @Test
    fun negativeDirectionPreconditionsRealSpectrumBeforeComplexCore() {
        val work = FloatArray(8) { (it + 1).toFloat() }
        var capturedBeforeCore = FloatArray(0)

        S5MegpoidNativeRealSpectrumSplitJoin.transformInPlace(
            work = work,
            fftSize = 8,
            direction = S5MegpoidNativeFftDirection.NEGATIVE,
            integerSchedule = schedule(),
            floatCoefficients = coefficients(),
            complexKernel = identityCore { values, direction ->
                assertEquals(S5MegpoidNativeFftDirection.NEGATIVE, direction)
                capturedBeforeCore = values.copyOf()
            }
        )

        assertArrayEquals(
            floatArrayOf(1.5f, -0.5f, -7f, 4f, 5f, 6f, 17f, 8f),
            capturedBeforeCore,
            0f
        )
        assertArrayEquals(capturedBeforeCore, work, 0f)
    }

    @Test
    fun rejectsInsufficientTwiddleGeometryBeforeMutatingWorkOrCallingCore() {
        val work = FloatArray(8) { (it + 1).toFloat() }
        val original = work.copyOf()
        var calls = 0

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeRealSpectrumSplitJoin.transformInPlace(
                work = work,
                fftSize = 8,
                direction = S5MegpoidNativeFftDirection.NEGATIVE,
                integerSchedule = intArrayOf(2, 2),
                floatCoefficients = floatArrayOf(0f, 0f, 0f),
                complexKernel = identityCore { _, _ -> calls++ }
            )
        }

        assertEquals(0, calls)
        assertArrayEquals(original, work, 0f)
    }

    @Test
    fun rejectsNonFiniteInputBeforeCallingDirectionKernel() {
        val work = floatArrayOf(1f, 2f, 3f, 4f, Float.NaN, 6f, 7f, 8f)
        var calls = 0

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeRealSpectrumSplitJoin.transformInPlace(
                work = work,
                fftSize = 8,
                direction = S5MegpoidNativeFftDirection.POSITIVE,
                integerSchedule = schedule(),
                floatCoefficients = coefficients(),
                complexKernel = identityCore { _, _ -> calls++ }
            )
        }
        assertEquals(0, calls)
    }
}
