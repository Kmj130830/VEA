package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftRadixEightPrepassTest {
    @Test
    fun matchesTheNative128FloatPrepassReferenceVector() {
        val work = FloatArray(130) { index ->
            (index - 64).toFloat() * 0.015625f + (index % 5).toFloat() * 0.003f
        }
        val coefficients = FloatArray(160) { index ->
            0.25f - index.toFloat() * 0.002f + (index % 3).toFloat() * 0.001f
        }
        val expected = floatArrayOf(
            -0.978999972f, -0.919499993f, -0.845000029f, -0.785499990f,
            -0.725999951f, -0.666499972f, -0.606999993f, -0.532500029f,
            -0.472999990f, -0.413499981f, -0.354000002f, -0.294499993f,
            -0.219999999f, -0.160499990f, -0.100999981f, -0.0415000021f,
            0.0180000067f, 0.0925000012f, 0.152000040f, 0.211500049f,
            0.270999998f, 0.330500007f, 0.405000001f, 0.464500040f,
            0.524000049f, 0.583500028f, 0.643000007f, 0.717499971f,
            0.777000070f, 0.836500049f, 0.896000028f, 0.955500007f,
            -0.996999979f, -1.011999960f, -1.011999960f, -0.997000039f,
            -0.981999993f, -0.996999979f, -1.011999960f, -1.011999960f,
            -0.997000039f, -0.981999993f, -0.997000098f, -1.011999960f,
            -1.011999960f, -0.997000039f, -0.981999993f, -0.997000098f,
            -1.011999960f, -1.012000080f, -0.996999979f, -0.981999993f,
            -0.996999979f, -1.011999960f, -1.012000080f, -0.996999979f,
            -0.981999993f, -0.996999979f, -1.011999960f, -1.012000080f,
            -0.996999979f, -0.981999993f, -0.996999979f, -1.011999960f,
            -0.0149999857f, -1.993999960f, 0.225067988f, -0.229623973f,
            0.210944965f, -0.212953970f, 0.195411965f, -0.197405979f,
            0.176792011f, -0.184827983f, 0.160283998f, -0.164722964f,
            0.148680985f, -0.148439974f, 0.128575981f, -0.136611953f,
            0.243267968f, -0.243267968f, 0.136611968f, -0.128575996f,
            0.148439974f, -0.148680970f, 0.164722979f, -0.160283998f,
            0.184827954f, -0.176791981f, 0.197405979f, -0.195411965f,
            0.212953985f, -0.210944980f, 0.229623973f, -0.225067973f,
            -2.008999820f, 0f, -0.222999007f, 0.220989987f, -0.208875984f,
            0.197839975f, -0.187435985f, 0.185441986f, -0.172187984f,
            0.172788993f, -0.160719961f, 0.152683973f, -0.140629992f,
            0.138620988f, -0.126551986f, 0.122682974f, 0.243267968f,
            -0.243267968f, -0.122682966f, 0.126552001f, -0.138620973f,
            0.140629977f, -0.152683988f, 0.160719991f, -0.172788978f,
            0.172187999f, -0.185441986f, 0.187435985f, -0.197839960f,
            0.208875999f, -0.220989957f, 0.222998977f
        )

        S5MegpoidNativeFftRadixEightPrepass.transformInPlace(
            stageSize = 128,
            work = work,
            coefficientTable = coefficients,
            coefficientOffset = 64
        )

        assertArrayEquals(expected, work.copyOfRange(0, 128), 2e-6f)
        assertEquals(0.0f, work[128], 0f)
        assertEquals(0.015625f + 4f * 0.003f, work[129], 0f)
    }

    @Test
    fun rejectsInvalidStageAndInsufficientArrays() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftRadixEightPrepass.transformInPlace(
                stageSize = 12,
                work = FloatArray(128),
                coefficientTable = FloatArray(160)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftRadixEightPrepass.transformInPlace(
                stageSize = 128,
                work = FloatArray(127),
                coefficientTable = FloatArray(160)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftRadixEightPrepass.transformInPlace(
                stageSize = 128,
                work = FloatArray(128),
                coefficientTable = FloatArray(95),
                coefficientOffset = 64
            )
        }
    }

    @Test
    fun supportsThe64FloatRecursivePrepassGeometry() {
        val work = FloatArray(64) { index -> index.toFloat() * 0.01f - 0.2f }
        val coefficients = FloatArray(96) { index -> 0.3f - index.toFloat() * 0.001f }
        val beforeTail = work.copyOfRange(56, 64)

        S5MegpoidNativeFftRadixEightPrepass.transformInPlace(
            stageSize = 64,
            work = work,
            coefficientTable = coefficients,
            coefficientOffset = 16
        )

        assertEquals(64, work.size)
        assertArrayEquals(FloatArray(8) { work[56 + it] }, beforeTail, 1e3f)
    }
}
