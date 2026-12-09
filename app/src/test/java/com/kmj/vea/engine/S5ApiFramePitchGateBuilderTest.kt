package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class S5ApiFramePitchGateBuilderTest {
    @Test
    fun exactSpecialLabelsReturnOneBeforeOtherConditions() {
        val labels = listOf("SIL", "Sil", "BR", "Br")
        val events = labels.mapIndexed { index, label ->
            event(index.toDouble(), index + 1.0, label, f0Hz = 100f, flagAt15 = 0)
        }

        assertArrayEquals(
            floatArrayOf(1f, 1f, 1f, 1f),
            S5ApiFramePitchGateBuilder.buildEventValues(events),
            0f
        )
    }

    @Test
    fun firstOrdinaryEventUsesTheFlagAndExactLowercaseSilenceCheck() {
        val firstWithoutFlag = event(0.0, 1.0, "a", f0Hz = 100f, flagAt15 = 0)
        val firstWithFlag = event(0.0, 1.0, "a", f0Hz = 100f, flagAt15 = 1)
        val lowercaseSilenceWithFlag =
            event(0.0, 1.0, "sil", f0Hz = 100f, flagAt15 = 1)
        val uppercaseSilence =
            event(0.0, 1.0, "SIL", f0Hz = 100f, flagAt15 = 0)

        assertArrayEquals(
            floatArrayOf(0f),
            S5ApiFramePitchGateBuilder.buildEventValues(listOf(firstWithoutFlag)),
            0f
        )
        assertArrayEquals(
            floatArrayOf(1f),
            S5ApiFramePitchGateBuilder.buildEventValues(listOf(firstWithFlag)),
            0f
        )
        assertArrayEquals(
            floatArrayOf(0f),
            S5ApiFramePitchGateBuilder.buildEventValues(listOf(lowercaseSilenceWithFlag)),
            0f
        )
        assertArrayEquals(
            floatArrayOf(1f),
            S5ApiFramePitchGateBuilder.buildEventValues(listOf(uppercaseSilence)),
            0f
        )
    }

    @Test
    fun previousCategoryUsesUnsignedNativeUnderflowBehavior() {
        val previousSilence = event(99.0, 100.0, "sil", f0Hz = 0f)
        val previousGlide = event(99.0, 100.0, "y", f0Hz = 0f)
        val current = event(100.0, 101.0, "a", f0Hz = 50f, flagAt15 = 0)

        val silenceResult = S5ApiFramePitchGateBuilder.buildEventValues(
            listOf(previousSilence, current)
        )
        val glideResult = S5ApiFramePitchGateBuilder.buildEventValues(
            listOf(previousGlide, current)
        )

        assertEquals(0f, silenceResult[1], 0f)
        assertEquals(1f, glideResult[1], 0f)
    }

    @Test
    fun currentCategoryConditionAndCurrentFlagControlTheGate() {
        val previous = event(99.0, 100.0, "y", f0Hz = 0f)
        val stopWithoutFlag = event(100.0, 101.0, "k", f0Hz = 50f, flagAt15 = 0)
        val stopWithFlag = event(100.0, 101.0, "k", f0Hz = 50f, flagAt15 = 1)

        assertArrayEquals(
            floatArrayOf(0f, 0f),
            S5ApiFramePitchGateBuilder.buildEventValues(listOf(previous, stopWithoutFlag)),
            0f
        )
        assertArrayEquals(
            floatArrayOf(0f, 1f),
            S5ApiFramePitchGateBuilder.buildEventValues(listOf(previous, stopWithFlag)),
            0f
        )
    }

    @Test
    fun rawNativeLookupDoesNotApplyTheEditorSpecialCategoryOverride() {
        assertEquals(1, S5ApiPhoneCategoryMap.resolve("SIL"))
        assertEquals(0, S5ApiPhoneCategoryMap.resolveRawNativeGroup("SIL"))

        // The gate has its own earlier exact-label override, independent of
        // the raw category value returned for this same spelling.
        val uppercaseSilence = event(0.0, 1.0, "SIL", f0Hz = 0f, flagAt15 = 0)
        assertEquals(
            1f,
            S5ApiFramePitchGateBuilder.buildEventValues(listOf(uppercaseSilence))[0],
            0f
        )
    }

    @Test
    fun previousEndF0GuardUsesStrictLessThanAndTheCurrentFlag() {
        val previous = event(98.0, 99.0, "y", f0Hz = 0f)
        val guardedWithoutFlag = event(99.0, 100.0, "a", f0Hz = 50f, flagAt15 = 0)
        val guardedWithFlag = event(99.0, 100.0, "a", f0Hz = 50f, flagAt15 = 1)
        val equalityBoundary = event(99.0, 100.0, "a", f0Hz = 49f, flagAt15 = 0)

        assertEquals(
            0f,
            S5ApiFramePitchGateBuilder.buildEventValues(
                listOf(previous, guardedWithoutFlag)
            )[1],
            0f
        )
        assertEquals(
            1f,
            S5ApiFramePitchGateBuilder.buildEventValues(
                listOf(previous, guardedWithFlag)
            )[1],
            0f
        )
        assertEquals(
            1f,
            S5ApiFramePitchGateBuilder.buildEventValues(
                listOf(previous, equalityBoundary)
            )[1],
            0f
        )
    }

    @Test
    fun expandsGateValuesWithNativeCeilFrameBoundaries() {
        val actual = S5ApiFramePitchGateBuilder.build(
            events = listOf(
                event(0.0, 0.006, "a", f0Hz = 220f, flagAt15 = 0),
                event(0.006, 0.010, "SIL", f0Hz = 0f, flagAt15 = 0)
            ),
            framePeriodSeconds = 0.004f
        )

        assertArrayEquals(floatArrayOf(0f, 0f, 1f), actual, 0f)
    }

    private fun event(
        start: Double,
        end: Double,
        label: String,
        f0Hz: Float,
        flagAt15: Int = 0
    ) = VsmPhoneEvent(
        startSeconds = start,
        endSeconds = end,
        phoneLabel = label,
        opaqueSourceU32 = 0,
        opaqueSourceF32 = f0Hz,
        opaqueSourceU8At15 = flagAt15
    )
}
