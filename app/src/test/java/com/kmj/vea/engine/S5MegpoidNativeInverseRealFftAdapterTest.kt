package com.kmj.vea.engine

import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidNativeInverseRealFftAdapterTest {
    private fun adapter(fftSize: Int) = S5MegpoidNativeInverseRealFftAdapter(
        fftSize = fftSize,
        plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(fftSize),
        complexKernel = S5MegpoidNativeFftComplexDirectionKernelSelector
    )

    @Test
    fun matchesNormalizedReferenceTimesNativeFrameScaleForSmallDirectionKernels() {
        val random = Random(0xC1C0)
        for (fftSize in listOf(8, 16, 32)) {
            val spectrum = FloatArray(fftSize + 2) {
                random.nextFloat() * 4f - 2f
            }
            // DC and Nyquist imaginary values are outside the real one-sided domain.
            spectrum[1] = 0f
            spectrum[fftSize + 1] = 0f
            val original = spectrum.copyOf()

            val expected = S5MegpoidInverseRealFft(fftSize).transform(
                interleavedSpectrum = spectrum,
                alternatingBinSign = false
            ).map { it * fftSize.toFloat() }.toFloatArray()
            val actual = adapter(fftSize).transform(
                interleavedSpectrum = spectrum,
                alternatingBinSign = false
            )

            assertEquals(fftSize, actual.size)
            assertArrayEquals("N=$fftSize", expected, actual, 2.0e-3f)
            assertArrayEquals(original, spectrum, 0f)
            assertTrue(actual.all { it.isFinite() })
        }
    }

    @Test
    fun matches1024PointDcCosineAndSineFramesAtNativeRawScale() {
        val fftSize = 1024
        val native = adapter(fftSize)

        val dcSpectrum = FloatArray(fftSize + 2)
        dcSpectrum[0] = fftSize.toFloat()
        val dc = native.transform(dcSpectrum)
        val dcMismatch = dc.indices.firstOrNull { index ->
            kotlin.math.abs(dc[index] - fftSize.toFloat()) > 2.0e-2f
        }
        if (dcMismatch != null) {
            val dcMin = dc.minOrNull()
            val dcMax = dc.maxOrNull()
            val mean = dc.sum().toDouble() / dc.size.toDouble()
            throw AssertionError(
                "N=1024 DC mismatch at sample=$dcMismatch " +
                    "actual=${dc[dcMismatch]} expected=$fftSize " +
                    "min=$dcMin max=$dcMax mean=$mean"
            )
        }

        val cosineSpectrum = FloatArray(fftSize + 2)
        cosineSpectrum[2] = fftSize * 0.5f
        val cosine = native.transform(cosineSpectrum)
        val expectedCosine = FloatArray(fftSize) { sample ->
            (fftSize * kotlin.math.cos(
                2.0 * Math.PI * sample.toDouble() / fftSize
            )).toFloat()
        }
        val cosineMismatch = cosine.indices.firstOrNull { sample ->
            kotlin.math.abs(expectedCosine[sample] - cosine[sample]) > 2.0e-2f
        }
        if (cosineMismatch != null) {
            val maxError = cosine.indices.maxOf { sample ->
                kotlin.math.abs(expectedCosine[sample] - cosine[sample])
            }
            throw AssertionError(
                "N=1024 cosine mismatch at sample=$cosineMismatch " +
                    "actual=${cosine[cosineMismatch]} expected=${expectedCosine[cosineMismatch]} " +
                    "maxError=$maxError min=${cosine.minOrNull()} max=${cosine.maxOrNull()}"
            )
        }

        val sineSpectrum = FloatArray(fftSize + 2)
        sineSpectrum[3] = -fftSize * 0.5f
        val sine = native.transform(sineSpectrum)
        val expectedSine = FloatArray(fftSize) { sample ->
            (fftSize * kotlin.math.sin(
                2.0 * Math.PI * sample.toDouble() / fftSize
            )).toFloat()
        }
        val sineMismatch = sine.indices.firstOrNull { sample ->
            kotlin.math.abs(expectedSine[sample] - sine[sample]) > 2.0e-2f
        }
        if (sineMismatch != null) {
            val maxError = sine.indices.maxOf { sample ->
                kotlin.math.abs(expectedSine[sample] - sine[sample])
            }
            throw AssertionError(
                "N=1024 sine mismatch at sample=$sineMismatch " +
                    "actual=${sine[sineMismatch]} expected=${expectedSine[sineMismatch]} " +
                    "maxError=$maxError min=${sine.minOrNull()} max=${sine.maxOrNull()}"
            )
        }
    }

    @Test
    fun diagnostic1024DcSnapshotsAcrossRealSplitCb90AndOuterStages() {
        val fftSize = 1024
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(fftSize)
        val work = FloatArray(fftSize + 2)
        work[0] = fftSize.toFloat()
        work[0] += work[0]
        work[1] += work[1]

        val identityCore = S5MegpoidNativeComplexDirectionKernel {
                _, _, _, _, _ -> Unit
        }
        S5MegpoidNativeRealSpectrumSplitJoin.transformInPlace(
            work = work,
            fftSize = fftSize,
            direction = S5MegpoidNativeFftDirection.NEGATIVE,
            integerSchedule = plan.integerSchedule,
            floatCoefficients = plan.floatCoefficients,
            complexKernel = identityCore
        )
        val afterSplit = work.copyOfRange(0, fftSize)

        S5MegpoidNativeFftReverseDirectionPreStage.transformInPlace(
            fftSize = fftSize,
            work = work,
            coefficientTable = plan.floatCoefficients
        )
        val afterCb90 = work.copyOfRange(0, fftSize)

        S5MegpoidNativeFft1024OuterStageExecutor.execute(
            work = work,
            coefficientTable = plan.floatCoefficients
        )
        val afterOuter = work.copyOfRange(0, fftSize)

        throw AssertionError(
            "split=${afterSplit.take(24)}; " +
                "cb90=${afterCb90.take(24)}; " +
                "outer=${afterOuter.take(48)}"
        )
    }

    @Test
    fun appliesTheUpstreamOddBinSignFlagBeforeNativeInteriorConjugation() {
        val fftSize = 16
        val spectrum = FloatArray(fftSize + 2) { index ->
            ((index * 7) % 19 - 9) * 0.125f
        }
        spectrum[1] = 0f
        spectrum[fftSize + 1] = 0f

        val expected = S5MegpoidInverseRealFft(fftSize).transform(
            interleavedSpectrum = spectrum,
            alternatingBinSign = true
        ).map { it * fftSize.toFloat() }.toFloatArray()
        val actual = adapter(fftSize).transform(
            interleavedSpectrum = spectrum,
            alternatingBinSign = true
        )

        assertArrayEquals(expected, actual, 2.0e-3f)
    }

    @Test
    fun rejectsWrongGeometryAndNonFiniteInputBeforeReturningSamples() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeInverseRealFftAdapter(
                fftSize = 12,
                plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(16),
                complexKernel = S5MegpoidNativeFftComplexDirectionKernelSelector
            )
        }

        val native = adapter(8)
        assertThrows(IllegalArgumentException::class.java) {
            native.transform(FloatArray(8))
        }
        assertThrows(IllegalArgumentException::class.java) {
            native.transform(FloatArray(10).also { it[3] = Float.NaN })
        }
    }

    @Test
    fun keepsNyquistAndDcInTheirNativePackedSlots() {
        val fftSize = 8
        val dcSpectrum = FloatArray(fftSize + 2)
        dcSpectrum[0] = fftSize.toFloat()
        val nyquistSpectrum = FloatArray(fftSize + 2)
        nyquistSpectrum[fftSize] = fftSize.toFloat()

        val dc = adapter(fftSize).transform(dcSpectrum)
        val nyquist = adapter(fftSize).transform(nyquistSpectrum)

        for (sample in 0 until fftSize) {
            assertEquals(fftSize.toFloat(), dc[sample], 1.0e-4f)
            assertEquals(
                if (sample and 1 == 0) fftSize.toFloat() else -fftSize.toFloat(),
                nyquist[sample],
                1.0e-4f
            )
        }
    }
}
