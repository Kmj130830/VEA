package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftRadixEightAlternatePrepassTest {
    @Test
    fun matchesTheNative128FloatAlternatePrepassReferenceVector() {
        val work = FloatArray(130) { index ->
            (index - 64).toFloat() * 0.015625f + (index % 5).toFloat() * 0.003f
        }.also {
            it[128] = 42.25f
            it[129] = -12.5f
        }
        val coefficients = FloatArray(100) { index ->
            0.25f - index.toFloat() * 0.002f + (index % 3).toFloat() * 0.001f
        }
        val expected = floatArrayOf(
            -1.27539420f, -1.21538699f, -0.168948993f, -0.587672949f,
            -0.201052994f, -0.558560014f, -0.232370973f, -0.524266005f,
            -0.264859021f, -0.491762996f, -0.296962976f, -0.462650001f,
            -0.326076001f, -0.430545986f, -0.355188996f, -0.401433021f,
            1.30327439f, 1.22951734f, -0.421986043f, -0.334635973f,
            -0.451098979f, -0.305522978f, -0.483203024f, -0.276409984f,
            -0.512315989f, -0.244305998f, -0.544818997f, -0.211817995f,
            -0.579113007f, -0.180499986f, -0.608226001f, -0.148395985f,
            -0.755855739f, -0.723362982f, 0.115734741f, -0.346088737f,
            0.116251975f, -0.314067006f, 0.129202247f, -0.290240765f,
            0.132354751f, -0.264821768f, 0.139597997f, -0.238364995f,
            0.155908257f, -0.219074786f, 0.167790741f, -0.202400774f,
            -0.850116014f, 0.859881043f, 0.203395247f, -0.168674752f,
            0.220842779f, -0.157565773f, 0.241238028f, -0.142029002f,
            0.268468261f, -0.135890752f, 0.294660777f, -0.133511767f,
            0.319591999f, -0.121334985f, 0.352387249f, -0.121922731f,
            -0.747638226f, -0.742881000f, -0.562913656f, -0.153463379f,
            -0.533880770f, -0.188230008f, -0.500149131f, -0.214514121f,
            -0.473378658f, -0.244178861f, -0.445535243f, -0.275885493f,
            -0.407723606f, -0.311324120f, -0.380318612f, -0.339004368f,
            0.843532324f, 0.853297353f, -0.318838120f, -0.400319129f,
            -0.291323632f, -0.427889824f, -0.255719244f, -0.465701491f,
            -0.224012628f, -0.493379116f, -0.194513619f, -0.520315349f,
            -0.168063745f, -0.554047048f, -0.133297130f, -0.582914114f,
            -1.22111177f, -1.24386907f, -0.333936632f, 0.119037613f,
            -0.309015006f, 0.113563240f, -0.284647882f, 0.124187067f,
            -0.250017583f, 0.130610138f, -0.241891459f, 0.141440749f,
            -0.214749396f, 0.154145136f, -0.193869621f, 0.159168601f,
            -1.25354671f, 1.17978966f, -0.159886852f, 0.194864124f,
            -0.155802608f, 0.216683134f, -0.144037470f, 0.244598776f,
            -0.133980379f, 0.253664136f, -0.128496617f, 0.289233625f,
            -0.118812010f, 0.314374268f, -0.125059858f, 0.340235114f
        )

        S5MegpoidNativeFftRadixEightAlternatePrepass.transformInPlace(
            stageSize = 128,
            work = work,
            coefficientTable = coefficients
        )

        val mismatches = expected.indices.filter { kotlin.math.abs(expected[it] - work[it]) > 2e-6f }
        println("F940_MISMATCHES=" + mismatches.take(24).joinToString { index ->
            "$index:${expected[index]}->${work[index]}"
        })
        println("F940_ACTUAL=" + work.take(128).joinToString(","))
        assertArrayEquals(expected, work.copyOfRange(0, 128), 2e-6f)
        assertEquals(42.25f, work[128], 0f)
        assertEquals(-12.5f, work[129], 0f)
    }

    @Test
    fun rejectsInvalidStageAndInsufficientArrays() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftRadixEightAlternatePrepass.transformInPlace(
                stageSize = 12,
                work = FloatArray(128),
                coefficientTable = FloatArray(100)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftRadixEightAlternatePrepass.transformInPlace(
                stageSize = 128,
                work = FloatArray(127),
                coefficientTable = FloatArray(100)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftRadixEightAlternatePrepass.transformInPlace(
                stageSize = 128,
                work = FloatArray(128),
                coefficientTable = FloatArray(63)
            )
        }
    }

    @Test
    fun supportsThe64FloatAlternatePrepassGeometryAndPreservesTail() {
        val work = FloatArray(66) { index -> index.toFloat() * 0.01f - 0.2f }.also {
            it[64] = 123.5f
            it[65] = -321.25f
        }
        val coefficients = FloatArray(48) { index -> 0.3f - index.toFloat() * 0.001f }

        S5MegpoidNativeFftRadixEightAlternatePrepass.transformInPlace(
            stageSize = 64,
            work = work,
            coefficientTable = coefficients,
            coefficientOffset = 5
        )

        assertEquals(123.5f, work[64], 0f)
        assertEquals(-321.25f, work[65], 0f)
    }
}
