package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidNativeForwardRealFftAdapterTest {
    private fun plan() : S5MegpoidNativeFftPlanDescriptorPayload {
        val geometry = S5MegpoidNativeFftPlanDescriptorLayout.forFftSize(8)
        return S5MegpoidNativeFftPlanDescriptorPayload(
            fftSize = 8,
            geometry = geometry,
            integerSchedule = intArrayOf(2, 2, 0, 0),
            floatCoefficients = floatArrayOf(0f, 0f, 0f, 0.75f)
        )
    }

    @Test
    fun appliesPositiveRealSpectrumSplitJoinAndOneSidedPacking() {
        val input = FloatArray(8) { (it + 1).toFloat() }
        val before = input.copyOf()
        var complexCalls = 0
        val kernel = S5MegpoidNativeForwardRealFftAdapter(
            fftSize = 8,
            plan = plan(),
            complexKernel = S5MegpoidNativeComplexDirectionKernel {
                    work, fftSize, direction, _, _ ->
                assertEquals(8, fftSize)
                assertEquals(S5MegpoidNativeFftDirection.POSITIVE, direction)
                complexCalls++
                // Identity core isolates the native real/complex wrapper.
                assertEquals(10, work.size)
            }
        )

        val spectrum = kernel.transform(input)

        assertEquals(1, complexCalls)
        assertEquals(5, kernel.binCount)
        assertEquals(10, spectrum.size)
        assertArrayEquals(
            floatArrayOf(3f, 0f, 11f, -10f, 5f, -6f, -1f, -14f, -1f, 0f),
            spectrum,
            0f
        )
        assertArrayEquals(before, input, 0f)
    }

    @Test
    fun smallNativeCoreAdapterMatchesPortableForwardRealFftAtEightPoints() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(8)
        val nativeBoundary = S5MegpoidNativeForwardRealFftAdapter(
            fftSize = 8,
            plan = plan,
            complexKernel = S5MegpoidNativeFftSmallComplexDirectionKernel
        )
        val portableReference = S5MegpoidForwardRealFft(8)
        val input = floatArrayOf(
            0.25f, -0.5f, 0.75f, -1f, 1.25f, -1.5f, 1.75f, -2f
        )

        assertArrayEquals(
            portableReference.transform(input),
            nativeBoundary.transform(input),
            1e-4f
        )
    }

    @Test
    fun runsTheComposedMegpoid1024ForwardRealFftStagesInto513Bins() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(1024)
        val kernel = S5MegpoidNativeForwardRealFftAdapter(
            fftSize = 1024,
            plan = plan,
            complexKernel = S5MegpoidNativeFftComplexDirectionKernelSelector
        )
        val input = FloatArray(1024) { index ->
            (kotlin.math.sin(index * 0.03125) * 0.75 +
                kotlin.math.cos(index * 0.0078125) * 0.2).toFloat()
        }
        val before = input.copyOf()

        val output = kernel.transform(input)

        assertEquals(513, kernel.binCount)
        assertEquals(1026, output.size)
        assertTrue(output.all { it.isFinite() })
        assertEquals(0f, output[1], 0f)
        assertEquals(0f, output[1025], 0f)
        assertArrayEquals(before, input, 0f)
        assertTrue(output.indices.any { output[it] != 0f })
    }

    @Test
    fun 1024PointImpulseMatchesTheExpectedFlatRealSpectrum() {
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(1024)
        val kernel = S5MegpoidNativeForwardRealFftAdapter(
            fftSize = 1024,
            plan = plan,
            complexKernel = S5MegpoidNativeFftComplexDirectionKernelSelector
        )
        val impulse = FloatArray(1024)
        impulse[0] = 1f

        val spectrum = kernel.transform(impulse)

        assertEquals(1026, spectrum.size)
        for (bin in 0..512) {
            assertEquals("real bin $bin", 1f, spectrum[bin * 2], 2.0e-3f)
            assertEquals("imaginary bin $bin", 0f, spectrum[bin * 2 + 1], 2.0e-3f)
        }
    }

    @Test
    fun rejectsPlanForAnotherFftSizeBeforeTransform() {
        val wrongPlan = plan()
        val calls = intArrayOf(0)
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeForwardRealFftAdapter(
                fftSize = 16,
                plan = wrongPlan,
                complexKernel = S5MegpoidNativeComplexDirectionKernel { _, _, _, _, _ ->
                    calls[0]++
                }
            )
        }
        assertEquals(0, calls[0])
    }

    @Test
    fun rejectsNonFiniteRealFrameBeforeCallingComplexCore() {
        val calls = intArrayOf(0)
        val kernel = S5MegpoidNativeForwardRealFftAdapter(
            fftSize = 8,
            plan = plan(),
            complexKernel = S5MegpoidNativeComplexDirectionKernel { _, _, _, _, _ ->
                calls[0]++
            }
        )

        assertThrows(IllegalArgumentException::class.java) {
            kernel.transform(floatArrayOf(1f, 2f, 3f, 4f, Float.NaN, 6f, 7f, 8f))
        }
        assertEquals(0, calls[0])
    }
}
