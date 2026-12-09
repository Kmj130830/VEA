package com.kmj.vea.engine

import kotlin.math.ceil

/**
 * Builds the 0/1 per-event gate consumed by S5API FUN_180078590, then expands
 * it over frame intervals using the same ceil(end / framePeriod) boundaries
 * as the F0 track.
 *
 * This is deliberately separate from the normalized phone-category feature
 * path. FUN_180025850 uses the raw, exact native category lookup
 * FUN_180021c50, not the editor alias/canonicalization helper.
 */
object S5ApiFramePitchGateBuilder {
    private val immediateOneLabels = setOf("SIL", "Sil", "BR", "Br")

    /**
     * Returns one float32 gate value per already-prepared 0x58-byte event.
     * The input must have passed VsmPhoneEventPreprocessor.preprocessFrameRenderEvents.
     */
    fun buildEventValues(preparedEvents: List<VsmPhoneEvent>): FloatArray {
        require(preparedEvents.isNotEmpty()) {
            "Native frame pitch gate requires at least one prepared event."
        }
        validatePreparedEvents(preparedEvents)

        return FloatArray(preparedEvents.size) { index ->
            val current = preparedEvents[index]
            if (current.phoneLabel in immediateOneLabels) {
                1f
            } else {
                val previousCategory = if (index == 0) {
                    0u
                } else {
                    S5ApiPhoneCategoryMap.resolveRawNativeGroup(
                        preparedEvents[index - 1].phoneLabel
                    ).toUInt()
                }
                val currentCategory =
                    S5ApiPhoneCategoryMap.resolveRawNativeGroup(current.phoneLabel).toUInt()

                // Preserve the native unsigned 32-bit subtraction in
                // FUN_180025850. Underflow for categories 0 and 1 is material.
                val categoryCondition =
                    (1u < currentCategory - 2u && 1u < currentCategory - 7u) ||
                        (6u < previousCategory - 2u)

                val previousEndBeforeF0Guard = index == 0 ||
                    preparedEvents[index - 1].endSeconds <
                    current.fundamentalFrequencyHz.toDouble() + F0_END_GUARD_HZ

                val nativeCondition = previousEndBeforeF0Guard || categoryCondition
                if (nativeCondition &&
                    (current.opaqueSourceU8At15 == 0 || current.phoneLabel == "sil")) {
                    0f
                } else {
                    1f
                }
            }
        }
    }

    /**
     * Preprocesses the source event list through the native 0x58-row path and
     * expands each event gate over its frame interval.
     */
    fun build(
        events: List<VsmPhoneEvent>,
        framePeriodSeconds: Float
    ): FloatArray {
        val prepared = VsmPhoneEventPreprocessor.preprocessFrameRenderEvents(events)
        return buildPrepared(prepared, framePeriodSeconds)
    }

    /** Expands gate values for a list already prepared by the 0x58-row path. */
    fun buildPrepared(
        preparedEvents: List<VsmPhoneEvent>,
        framePeriodSeconds: Float
    ): FloatArray {
        require(framePeriodSeconds.isFinite() && framePeriodSeconds > 0f) {
            "Native pitch-gate frame period must be finite and positive."
        }
        require(preparedEvents.isNotEmpty()) {
            "Native frame pitch gate requires at least one prepared event."
        }
        validatePreparedEvents(preparedEvents)

        val eventValues = buildEventValues(preparedEvents)
        val framePeriodDouble = framePeriodSeconds.toDouble()
        val totalFrameRatio = preparedEvents.last().endSeconds / framePeriodDouble
        require(totalFrameRatio.isFinite() && totalFrameRatio <= Int.MAX_VALUE.toDouble()) {
            "Native pitch-gate frame count exceeds the supported Int range."
        }
        val frameCount = ceil(totalFrameRatio).toLong().toInt()
        require(frameCount <= S5ApiTimedPhoneFrameAligner.MAX_SUPPORTED_FRAME_COUNT) {
            "Native pitch-gate frame count exceeds the Android allocation safety limit."
        }

        val result = FloatArray(frameCount)
        var frameCursor = 0
        for (index in preparedEvents.indices) {
            val endRatio = preparedEvents[index].endSeconds / framePeriodDouble
            require(endRatio.isFinite() && endRatio <= Int.MAX_VALUE.toDouble()) {
                "Phone event $index ends beyond the supported frame range."
            }
            val endFrame = minOf(frameCount.toLong(), ceil(endRatio).toLong()).toInt()
            if (endFrame > frameCursor) {
                result.fill(
                    element = eventValues[index],
                    fromIndex = frameCursor,
                    toIndex = endFrame
                )
            }
            frameCursor = endFrame
        }

        if (frameCursor < frameCount) {
            result.fill(
                element = eventValues.last(),
                fromIndex = frameCursor,
                toIndex = frameCount
            )
        }
        return result
    }

    private fun validatePreparedEvents(events: List<VsmPhoneEvent>) {
        var previousStart = -1.0
        var previousEnd = -1.0
        for ((index, event) in events.withIndex()) {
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
    }

    private const val F0_END_GUARD_HZ = 50.0
}
