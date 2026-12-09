package com.kmj.vea.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class S5ApiFramePitchTrackBuilderTest {
    @Test
    fun expandsPhoneF0ByCeilEndFrameWithoutInterpolation() {
        val actual = S5ApiFramePitchTrackBuilder.build(
            events = listOf(
                event(0.0, 0.006, "a", 220f),
                event(0.006, 0.010, "i", 330f)
            ),
            framePeriodSeconds = 0.004f
        )

        assertArrayEquals(floatArrayOf(220f, 220f, 330f), actual, 0f)
    }

    @Test
    fun composesF0TrackWithExistingGaussianFrameRows() {
        val actual = S5ApiFramePitchTrackBuilder.buildDistributionMatrix(
            events = listOf(
                event(0.0, 0.004, "a", 200f),
                event(0.004, 0.008, "i", 400f)
            ),
            framePeriodSeconds = 0.004f,
            distributionWidth = 2,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 500f
        )

        val expected = S5ApiFramePitchDistributionBuilder.buildFrameMajor(
            fundamentalFrequencyHzByFrame = floatArrayOf(200f, 400f),
            distributionWidth = 2,
            minimumFrequencyHz = 100f,
            maximumFrequencyHz = 500f
        )
        assertArrayEquals(expected, actual, 0f)
    }

    @Test
    fun appliesNativeFrameEventPreprocessingBeforeExpandingF0() {
        val actual = S5ApiFramePitchTrackBuilder.build(
            events = listOf(
                event(0.0, 0.015625, "a", 220f),
                event(0.015625, 0.016125, "i", 330f),
                event(0.03125, 0.046875, "u", 440f)
            ),
            framePeriodSeconds = 0.015625f
        )

        assertArrayEquals(
            floatArrayOf(220f, 220f, 440f),
            actual,
            0f
        )
    }

    @Test
    fun exactBoundaryDoesNotCreateAnExtraFrame() {
        val actual = S5ApiFramePitchTrackBuilder.build(
            events = listOf(event(0.0, 0.008, "a", 440f)),
            framePeriodSeconds = 0.004f
        )

        assertArrayEquals(floatArrayOf(440f, 440f), actual, 0f)
    }

    @Test
    fun keepsNativeCeilF0CountDistinctFromTruncatingPhoneFeatureCount() {
        val events = listOf(
            event(0.0, 0.006, "a", 220f),
            event(0.006, 0.010, "i", 330f)
        )

        val f0Track = S5ApiFramePitchTrackBuilder.build(events, 0.004f)
        val phoneAlignment = S5ApiTimedPhoneFrameAligner.align(
            events = events,
            framePeriodSeconds = 0.004f,
            eventControlForCategories2To13 = 0f
        )

        assertEquals(3, f0Track.size)
        assertEquals(2, phoneAlignment.frameCount)
    }

    @Test
    fun keepsZeroF0ValuesAndDoesNotApplyAnUnvoicedGuess() {
        val actual = S5ApiFramePitchTrackBuilder.build(
            events = listOf(
                event(0.0, 0.004, "sil", 0f),
                event(0.004, 0.008, "a", 220f)
            ),
            framePeriodSeconds = 0.004f
        )

        assertArrayEquals(floatArrayOf(0f, 220f), actual, 0f)
    }

    @Test
    fun rejectsEmptyOrUnorderedPreparedEventsAndInvalidFramePeriods() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFramePitchTrackBuilder.build(emptyList(), 0.004f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFramePitchTrackBuilder.build(
                listOf(event(0.0, 0.004, "a", 220f)),
                0f
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFramePitchTrackBuilder.buildPrepared(
                listOf(
                    event(0.0, 0.008, "a", 220f),
                    event(0.004, 0.006, "i", 330f)
                ),
                0.004f
            )
        }
    }

    private fun event(
        start: Double,
        end: Double,
        label: String,
        f0Hz: Float
    ) = VsmPhoneEvent(
        startSeconds = start,
        endSeconds = end,
        phoneLabel = label,
        opaqueSourceU32 = 0,
        opaqueSourceF32 = f0Hz
    )
}
