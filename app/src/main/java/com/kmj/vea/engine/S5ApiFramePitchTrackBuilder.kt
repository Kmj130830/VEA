package com.kmj.vea.engine

import kotlin.math.ceil

/**
 * Expands the per-phone F0 values into the frame-indexed track consumed by
 * S5API's Gaussian pitch-distribution stage.
 *
 * This ports FUN_1800782e0's observed event-boundary rule:
 * - output frame count = ceil(lastEvent.endSeconds / framePeriodSeconds);
 * - each event owns frames from the previous event's end-frame cursor up to
 *   ceil(event.endSeconds / framePeriodSeconds);
 * - every owned frame receives that event's source F0 value unchanged;
 * - any remaining tail reuses the final event's F0.
 *
 * The native function does not interpolate between event F0 values. It
 * performs piecewise-constant expansion. Its output count uses CEIL; the
 * separate FUN_18003ab70 phone-feature alignment uses a truncating integer
 * conversion. Do not force these independently produced arrays to equal
 * lengths without following the native consumer's own frame-index bounds.
 *
 * This class only builds the F0 track; S5ApiFramePitchDistributionBuilder
 * builds the Gaussian rows separately.
 */
object S5ApiFramePitchTrackBuilder {
    /**
     * Builds the complete frame-major Gaussian pitch matrix from timed phone
     * events. The F0 expansion and Gaussian row generation remain separate
     * implementations, matching the two native helpers.
     */
    fun buildDistributionMatrix(
        events: List<VsmPhoneEvent>,
        framePeriodSeconds: Float,
        distributionWidth: Int,
        minimumFrequencyHz: Float,
        maximumFrequencyHz: Float
    ): FloatArray {
        val f0ByFrame = build(
            events = events,
            framePeriodSeconds = framePeriodSeconds
        )
        return S5ApiFramePitchDistributionBuilder.buildFrameMajor(
            fundamentalFrequencyHzByFrame = f0ByFrame,
            distributionWidth = distributionWidth,
            minimumFrequencyHz = minimumFrequencyHz,
            maximumFrequencyHz = maximumFrequencyHz
        )
    }

    fun build(
        events: List<VsmPhoneEvent>,
        framePeriodSeconds: Float
    ): FloatArray {
        val preparedEvents =
            VsmPhoneEventPreprocessor.preprocessFrameRenderEvents(events)
        return buildPrepared(
            preparedEvents = preparedEvents,
            framePeriodSeconds = framePeriodSeconds
        )
    }

    /** Expands F0 values for an event list already prepared by the native 0x58 path. */
    fun buildPrepared(
        preparedEvents: List<VsmPhoneEvent>,
        framePeriodSeconds: Float
    ): FloatArray {
        require(framePeriodSeconds.isFinite() && framePeriodSeconds > 0f) {
            "Native pitch frame period must be finite and positive."
        }
        require(preparedEvents.isNotEmpty()) {
            "Native pitch-track construction requires at least one phone event."
        }

        var previousStart = -1.0
        var previousEnd = -1.0
        for ((index, event) in preparedEvents.withIndex()) {
            require(event.startSeconds.isFinite() && event.endSeconds.isFinite()) {
                "Phone event $index has a non-finite endpoint."
            }
            require(event.startSeconds >= 0.0 && event.endSeconds > event.startSeconds) {
                "Phone event $index must have a non-negative start and positive duration."
            }
            require(event.startSeconds >= previousStart && event.endSeconds >= previousEnd) {
                "Phone events must be ordered by non-decreasing start and end times."
            }
            require(event.fundamentalFrequencyHz.isFinite()) {
                "Phone event $index has a non-finite F0 value."
            }
            previousStart = event.startSeconds
            previousEnd = event.endSeconds
        }

        val framePeriodDouble = framePeriodSeconds.toDouble()
        val totalFrameRatio = preparedEvents.last().endSeconds / framePeriodDouble
        require(totalFrameRatio.isFinite() && totalFrameRatio <= Int.MAX_VALUE.toDouble()) {
            "Native pitch frame count exceeds the supported Int range."
        }
        val frameCount = ceil(totalFrameRatio).toLong().toInt()
        require(frameCount <= S5ApiTimedPhoneFrameAligner.MAX_SUPPORTED_FRAME_COUNT) {
            "Native pitch frame count exceeds the Android allocation safety limit."
        }

        val result = FloatArray(frameCount)
        var frameCursor = 0
        for ((index, event) in preparedEvents.withIndex()) {
            val endRatio = event.endSeconds / framePeriodDouble
            require(endRatio.isFinite() && endRatio <= Int.MAX_VALUE.toDouble()) {
                "Phone event $index ends beyond the supported frame range."
            }
            val endFrame = minOf(frameCount.toLong(), ceil(endRatio).toLong()).toInt()
            if (endFrame > frameCursor) {
                result.fill(
                    element = event.fundamentalFrequencyHz,
                    fromIndex = frameCursor,
                    toIndex = endFrame
                )
            }
            frameCursor = endFrame
        }

        // Keep the same explicit final-record tail behavior as FUN_1800782e0.
        if (frameCursor < frameCount) {
            result.fill(
                element = preparedEvents.last().fundamentalFrequencyHz,
                fromIndex = frameCursor,
                toIndex = frameCount
            )
        }
        return result
    }
}
