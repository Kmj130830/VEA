package com.kmj.vea.engine

/**
 * Three pitch values written by the Note-frame consumer in FUN_180147F00.
 *
 * The first value is the Note-local DirectPitches sample. The latter two
 * values are duplicates of the composed pitch-cents result written at
 * destination offsets +0x0C and +0x10.
 */
internal data class VsmComposedNotePitchFrame(
    val directPitchCents: Float,
    val composedPitchCents: Float,
    val composedPitchCentsDuplicate: Float
)

/** Owned output from the Note-local + provider pitch contribution join. */
internal class VsmComposedNotePitchFrameSnapshot(
    directPitchCentsByFrame: FloatArray,
    composedPitchCentsByFrame: FloatArray,
    composedPitchCentsDuplicateByFrame: FloatArray
) {
    private val directPitch = directPitchCentsByFrame.copyOf()
    private val composedPitch = composedPitchCentsByFrame.copyOf()
    private val composedPitchDuplicate = composedPitchCentsDuplicateByFrame.copyOf()

    init {
        require(directPitch.size == composedPitch.size &&
            composedPitch.size == composedPitchDuplicate.size) {
            "Composed Note pitch lanes must share one frame count."
        }
    }

    val frameCount: Int
        get() = directPitch.size

    fun frameAt(index: Int): VsmComposedNotePitchFrame {
        require(index in 0 until frameCount) {
            "Composed Note pitch frame index is outside the captured window."
        }
        return VsmComposedNotePitchFrame(
            directPitchCents = directPitch[index],
            composedPitchCents = composedPitch[index],
            composedPitchCentsDuplicate = composedPitchDuplicate[index]
        )
    }

    fun copyDirectPitchCents(): FloatArray = directPitch.copyOf()

    fun copyComposedPitchCents(): FloatArray = composedPitch.copyOf()

    fun copyComposedPitchCentsDuplicate(): FloatArray = composedPitchDuplicate.copyOf()

    /**
     * Converts the composed Note-state pitch lane to the native excitation F0
     * domain using the selected model's active pitch-range bounds.
     *
     * The native callback first clamps every cents value to [-6900, 6200]. Thus
     * the -Float.MAX_VALUE missing-pitch sentinel becomes -6900 cents before
     * F0 conversion; the resulting sub-40-Hz value bypasses the F0 bounds.
     * Callers that need to distinguish a missing point must inspect
     * copyComposedPitchCents() before converting.
     *
     * This does not align the Note-state frame origin with the separate 0x58
     * timed-phone pitch track or bind either lane to a renderer stage.
     */
    fun copyComposedFundamentalFrequencyHz(
        bounds: S5MegpoidFramePitchBounds = S5MegpoidFramePitchBounds.DEFAULT
    ): FloatArray = FloatArray(composedPitch.size) { index ->
        val callbackPitchCents = S5MegpoidRegionFrameStateBuilder.clampPitchCents(
            composedPitch[index]
        )
        S5MegpoidFramePitchConverter.fromPitchCents(callbackPitchCents, bounds)
    }

    /**
     * Diagnostic view of one composed pitch frame.
     *
     * Unlike the callback-compatible conversion above, this helper retains a
     * missing DirectPitches frame as null instead of applying the native
     * callback's -6900-cent fallback. It is suitable for analysis/display, not
     * as a replacement for the render callback input.
     */
    fun fundamentalFrequencyHzAt(
        frameIndex: Int,
        bounds: S5MegpoidFramePitchBounds
    ): Float? {
        require(frameIndex in 0 until frameCount) {
            "Composed Note pitch frame index is outside the captured window."
        }
        val pitchCents = composedPitch[frameIndex]
        if (pitchCents.toRawBits() ==
            VsmComposedNotePitchFrameBuilder.NATIVE_MISSING_DIRECT_PITCH.toRawBits()
        ) {
            return null
        }
        return S5MegpoidFramePitchConverter.fromPitchCents(pitchCents, bounds)
    }

    /** Converts the diagnostic lane while preserving missing frames as null. */
    fun copyFundamentalFrequencyHzByFrame(
        bounds: S5MegpoidFramePitchBounds
    ): List<Float?> = List(frameCount) { frameIndex ->
        fundamentalFrequencyHzAt(frameIndex, bounds)
    }
}

/**
 * Reconstructs the Note-local pitch join in FUN_180147F00.
 *
 * For a valid DirectPitches frame:
 *
 * `pitchCents = midiPitch * 100 - 6900 + directPitchCents + providerContributionCents`
 *
 * When the DirectPitches value equals the native -Float.MAX_VALUE sentinel,
 * all three output values remain sentinel. The provider contribution is
 * sampled by absolute render-frame index; a frame outside that vector
 * contributes zero, matching the native bounds check.
 *
 * This class does not identify the provider's editor-facing property or
 * connect the resulting values to a Megpoid tensor/PCM stage.
 */
internal object VsmComposedNotePitchFrameBuilder {
    const val DIRECT_PITCH_VALUE_OFFSET = 0x08
    const val COMPOSED_PITCH_VALUE_OFFSET = 0x0C
    const val COMPOSED_PITCH_DUPLICATE_OFFSET = 0x10

    const val NATIVE_MIDI_CENTS_BASE_OFFSET = -6900.0f
    const val CENTS_PER_MIDI_SEMITONE = 100.0f

    val NATIVE_MISSING_DIRECT_PITCH: Float
        get() = Float.fromBits(VsmNoteFrameCurveSnapshot.NATIVE_FRAME_FILL_SENTINEL_BITS)

    /**
     * Composes a scheduled note's actual DirectPitches curve on the VSM
     * render-frame timebase, then joins the provider contribution by absolute
     * frame index. This keeps note-relative tick expansion separate from the
     * already frame-indexed provider lane.
     *
     * The native DirectPitches converter uses a 44.1 kHz / 256-sample frame
     * coordinate with its 0.5-second render lead-in. Do not use this overload
     * for a different sample rate or substitute phone-event boundaries.
     */
    fun buildForScheduledNote(
        note: VsmScheduledNote,
        tempoMap: VsmTempoMap,
        windowStartFrameIndex: Long,
        frameCount: Int,
        providerPitchContributionCentsByFrame: FloatArray,
        providerTrackStartFrameIndex: Long = 0L
    ): VsmComposedNotePitchFrameSnapshot {
        require(note.sampleRate == VsmNoteDirectPitchFrameIndexBuilder.SAMPLE_RATE) {
            "VSM DirectPitches frame composition requires the native 44100 Hz timebase."
        }
        val directPitch = note.directPitchCurveSnapshot().expandNoteToFrames(
            frameStartIndex = windowStartFrameIndex,
            frameCount = frameCount,
            tempoMap = tempoMap,
            frameOriginTick = 0L,
            notePositionTick = note.absoluteStartTick
        )
        return build(
            noteMidiPitch = note.pitch,
            directPitchCentsByWindowFrame = directPitch,
            windowStartFrameIndex = windowStartFrameIndex,
            providerPitchContributionCentsByFrame = providerPitchContributionCentsByFrame,
            providerTrackStartFrameIndex = providerTrackStartFrameIndex
        )
    }

    fun build(
        noteMidiPitch: Int,
        directPitchCentsByWindowFrame: FloatArray,
        windowStartFrameIndex: Long,
        providerPitchContributionCentsByFrame: FloatArray,
        providerTrackStartFrameIndex: Long = 0L
    ): VsmComposedNotePitchFrameSnapshot {
        val direct = directPitchCentsByWindowFrame.copyOf()
        val composed = FloatArray(direct.size)
        val duplicate = FloatArray(direct.size)
        val midiBaseCents =
            noteMidiPitch.toFloat() * CENTS_PER_MIDI_SEMITONE + NATIVE_MIDI_CENTS_BASE_OFFSET
        val sentinel = NATIVE_MISSING_DIRECT_PITCH

        for (windowIndex in direct.indices) {
            val directPitchValue = direct[windowIndex]
            if (directPitchValue == sentinel) {
                composed[windowIndex] = sentinel
                duplicate[windowIndex] = sentinel
                continue
            }

            val absoluteFrameIndex = Math.addExact(windowStartFrameIndex, windowIndex.toLong())
            val providerArrayIndex = Math.subtractExact(
                absoluteFrameIndex,
                providerTrackStartFrameIndex
            )
            val providerContribution = if (
                providerArrayIndex >= 0L &&
                providerArrayIndex < providerPitchContributionCentsByFrame.size.toLong()
            ) {
                providerPitchContributionCentsByFrame[providerArrayIndex.toInt()]
            } else {
                0.0f
            }

            val pitchCents = midiBaseCents + directPitchValue + providerContribution
            composed[windowIndex] = pitchCents
            duplicate[windowIndex] = pitchCents
        }

        return VsmComposedNotePitchFrameSnapshot(
            directPitchCentsByFrame = direct,
            composedPitchCentsByFrame = composed,
            composedPitchCentsDuplicateByFrame = duplicate
        )
    }
}
