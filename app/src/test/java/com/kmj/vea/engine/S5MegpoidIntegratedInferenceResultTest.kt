package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidIntegratedInferenceResultTest {
    private fun sequenceResult(): PreparedMegpoidExplicitPhoneSequenceResult =
        PreparedMegpoidExplicitPhoneSequenceResult(
            alignment = VsmNotePhoneAlignmentResult(
                events = emptyList(),
                alignedNoteCount = 0,
                explicitPhoneCount = 0,
                silenceEventCount = 0,
                fallbackPhoneLabels = emptyList()
            ),
            phoneFeatureMatrix = S5ApiDefaultPhoneFeatureMatrix(
                rowCount = 0,
                rowWidth = 1,
                values = FloatArray(0)
            ),
            sequenceOutput = S5MegpoidSequenceTransitionOutput(
                features = FloatArray(0),
                channels = 0,
                positions = 0
            )
        )

    @Test
    fun storesPcmDefensivelyAndKeepsSequenceResult() {
        val source = floatArrayOf(-0.5f, 0.0f, 0.75f)
        val sequence = sequenceResult()
        val result = S5MegpoidIntegratedInferenceResult(sequence, source)

        source[0] = 99f
        val returned = result.copyPcmSamples()
        returned[1] = 99f

        assertEquals(3, result.sampleCount)
        assertArrayEquals(floatArrayOf(-0.5f, 0.0f, 0.75f), result.copyPcmSamples(), 0f)
        assertEquals(sequence, result.phoneSequenceResult)
    }

    @Test
    fun rejectsEmptyPcm() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidIntegratedInferenceResult(sequenceResult(), FloatArray(0))
        }
    }

    @Test
    fun rejectsNonFinitePcm() {
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidIntegratedInferenceResult(
                sequenceResult(),
                floatArrayOf(0f, Float.NaN)
            )
        }
    }
}
