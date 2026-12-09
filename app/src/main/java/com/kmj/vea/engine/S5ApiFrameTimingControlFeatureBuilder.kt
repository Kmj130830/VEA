package com.kmj.vea.engine

/**
 * Reconstructs the four-value suffix assembled in FUN_18003ab70 before
 * calling FUN_180076080 in its timed-phone frame path.
 *
 * Native suffix order:
 * 0. adjusted relative-start / selected duration
 * 1. one minus that ratio
 * 2. one minus tanhf(relativeStart * 10)
 * 3. tanhf((relativeStart - duration) * 10) plus one
 *
 * The source event row is copied first; these four values follow it.
 * This helper does not change the separate FUN_18003e920 projection path.
 */
object S5ApiFrameTimingControlFeatureBuilder {
    const val SUFFIX_FEATURE_COUNT = 4

    private const val MIN_START = 0.09230769f
    private const val END_BLEND = 0.27692306f
    private const val START_BLEND_SCALE = 0.030769259f
    private const val MAX_ACTIVE_DURATION = 0.4f
    private const val TIME_SCALE = 10f

    fun appendSuffix(
        phoneRows: S5ApiFrameAlignedPhoneFeatureMatrix,
        frameAlignment: S5ApiTimedPhoneFrameAlignment
    ): S5ApiFrameAlignedPhoneFeatureMatrix {
        require(phoneRows.frameCount == frameAlignment.frameCount) {
            "Phone-feature rows and native timing metadata must have the same frame count."
        }

        val outputWidthLong = phoneRows.featureWidth.toLong() + SUFFIX_FEATURE_COUNT
        require(outputWidthLong <= Int.MAX_VALUE.toLong()) {
            "Native timed-frame input width exceeds the supported Int range."
        }
        val outputWidth = outputWidthLong.toInt()
        val outputCount = phoneRows.frameCount.toLong() * outputWidthLong
        require(outputCount <= Int.MAX_VALUE.toLong()) {
            "Native timed-frame input exceeds the supported FloatArray size."
        }

        val relativeStarts = frameAlignment.copyRelativeStartSeconds()
        val durations = frameAlignment.copyEventDurationSeconds()
        val controls = frameAlignment.copyEventControls()
        require(relativeStarts.size == phoneRows.frameCount &&
            durations.size == phoneRows.frameCount &&
            controls.size == phoneRows.frameCount) {
            "Native timing/control arrays changed geometry while being copied."
        }

        val output = FloatArray(outputCount.toInt())
        for (frame in 0 until phoneRows.frameCount) {
            val sourceOffset = frame * phoneRows.featureWidth
            val destinationOffset = frame * outputWidth
            phoneRows.values.copyInto(
                destination = output,
                destinationOffset = destinationOffset,
                startIndex = sourceOffset,
                endIndex = sourceOffset + phoneRows.featureWidth
            )

            val relativeStart = relativeStarts[frame]
            val duration = durations[frame]
            val eventControl = controls[frame]
            require(relativeStart.isFinite() && duration.isFinite() &&
                duration > 0f && eventControl.isFinite()) {
                "Frame $frame contains invalid native timing/control inputs."
            }

            val adjustedStart = when {
                eventControl <= 0f ||
                    duration <= MAX_ACTIVE_DURATION ||
                    relativeStart <= MIN_START -> relativeStart

                relativeStart < duration - END_BLEND ->
                    (relativeStart - MIN_START) *
                        (START_BLEND_SCALE / (duration - END_BLEND - MIN_START)) +
                        MIN_START

                else -> MAX_ACTIVE_DURATION - (duration - relativeStart)
            }
            val selectedDuration = if (eventControl <= 0f) {
                duration
            } else {
                minOf(duration, MAX_ACTIVE_DURATION)
            }
            require(selectedDuration.isFinite() && selectedDuration > 0f) {
                "Frame $frame produced an invalid native timing denominator."
            }

            val startRatio = adjustedStart / selectedDuration
            val suffixOffset = destinationOffset + phoneRows.featureWidth
            output[suffixOffset] = startRatio
            output[suffixOffset + 1] = 1f - startRatio
            output[suffixOffset + 2] =
                1f - S5ApiFrameMath.standardTanh(relativeStart * TIME_SCALE)
            output[suffixOffset + 3] =
                S5ApiFrameMath.standardTanh((relativeStart - duration) * TIME_SCALE) + 1f
        }

        return S5ApiFrameAlignedPhoneFeatureMatrix(
            frameCount = phoneRows.frameCount,
            featureWidth = outputWidth,
            values = output
        )
    }
}
