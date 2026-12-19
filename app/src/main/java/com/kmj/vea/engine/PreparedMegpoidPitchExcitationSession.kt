package com.kmj.vea.engine

/**
 * Utterance-local bridge from VSM-composed pitch frames to the native-aligned
 * AI Megpoid excitation provider.
 *
 * This deliberately delegates pitch clamping, model pitch-range conversion,
 * excitation generation and history advancement to the recovered native
 * session implementation. It does not combine notes into VSM frames or
 * claim that the excitation spectrum is the final acoustic model spectrum.
 *
 * Keep one instance for consecutive windows of the same utterance. Call
 * [reset] only when beginning a new utterance.
 */
internal class PreparedMegpoidPitchExcitationSession(
    private val nativeSession: S5MegpoidForwardExcitationSession
) {
    val processedFrameCount: Long
        get() = nativeSession.processedFrameCount

    @Synchronized
    fun process(
        pitchWindow: VsmComposedNotePitchFrameSnapshot
    ): List<S5MegpoidNativeExcitationFrameOutput> =
        nativeSession.processNativeProviderFramesFromComposedPitch(pitchWindow)

    @Synchronized
    fun reset(initialPhase: Float = 0f) {
        nativeSession.reset(initialPhase = initialPhase)
    }
}
