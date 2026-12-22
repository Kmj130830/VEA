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
        val dcMismatches = dc.indices.filter { index ->
            kotlin.math.abs(dc[index] - fftSize.toFloat()) > 2.0e-2f
        }
        if (dcMismatches.isNotEmpty()) {
            val firstMismatches = dcMismatches.take(96).joinToString { index ->
                "$index=${dc[index]}"
            }
            val firstSamples = dc.take(96).joinToString()
            val dcMin = dc.minOrNull()
            val dcMax = dc.maxOrNull()
            val mean = dc.sum().toDouble() / dc.size.toDouble()
            throw AssertionError(
                "N=1024 DC mismatch count=${dcMismatches.size}; " +
                    "firstSamples=[$firstSamples]; " +
                    "firstMismatches=[$firstMismatches]; " +
                    "expected=$fftSize min=$dcMin max=$dcMax mean=$mean"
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
    fun diagnosticCompares1024CosineWithEachReverseStageBypass() {
        val fftSize = 1024
        val plan = S5MegpoidNativeFftPlanDescriptorBuilder.build(fftSize)
        val spectrum = FloatArray(fftSize + 2).also { it[2] = fftSize * 0.5f }
        val expected = FloatArray(fftSize) { sample ->
            (fftSize * kotlin.math.cos(
                2.0 * Math.PI * sample.toDouble() / fftSize
            )).toFloat()
        }

        fun render(includePre: Boolean, includeOuter: Boolean, includePost: Boolean): FloatArray {
            val core = S5MegpoidNativeComplexDirectionKernel {
                    work, size, direction, integerSchedule, coefficients ->
                require(size == fftSize)
                require(direction == S5MegpoidNativeFftDirection.NEGATIVE)
                if (includePre) {
                    S5MegpoidNativeFftReverseDirectionPreStage.transformInPlace(
                        fftSize = size,
                        work = work,
                        coefficientTable = coefficients
                    )
                }
                if (includeOuter) {
                    S5MegpoidNativeFft1024OuterStageExecutor.execute(
                        work = work,
                        coefficientTable = coefficients,
                        fftSize = size
                    )
                }
                if (includePost) {
                    S5MegpoidNativeFftReverseDirectionPostStage1024.apply(
                        fftSize = size,
                        work = work,
                        integerSchedule = integerSchedule
                    )
                }
            }
            return S5MegpoidNativeInverseRealFftAdapter(
                fftSize = fftSize,
                plan = plan,
                complexKernel = core
            ).transform(spectrum)
        }

        val variants = listOf(
            "full" to Triple(true, true, true),
            "without-post" to Triple(true, true, false),
            "without-pre" to Triple(false, true, true),
            "without-outer" to Triple(true, false, true),
            "pre-only" to Triple(true, false, false),
            "outer-only" to Triple(false, true, false)
        )
        val report = variants.map { (name, flags) ->
            val output = render(flags.first, flags.second, flags.third)
            val mismatch = output.indices.maxBy { index ->
                kotlin.math.abs(output[index] - expected[index])
            }
            val maxError = kotlin.math.abs(output[mismatch] - expected[mismatch])
            name + ":maxError=" + maxError + "@" + mismatch + ":actual=" + output[mismatch]
        }.joinToString("; ")
        println("N=1024 reverse-stage bypass diagnostic: " + report)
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
