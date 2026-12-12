package com.kmj.vea.engine

/** Recovered JPN G2PA manager language key for this VSM build. */
object G2paJapaneseManagerContract {
    const val LANGUAGE_ID: Int = 0
}

/**
 * Ordered read-only plan for the Japanese G2PA segment and nasal-tail stages.
 *
 * The segment plan preserves the explicitly selected candidate index and
 * 32-bit language field. The native JPN manager getter returns language ID
 * zero for this VSM build; its type remains 32-bit. The tail
 * plan must be derived from Note snapshots read after
 * the segment setters have completed; this model does not simulate those
 * native mutations or claim they were executed.
 */
data class G2paJapaneseSyllableProcessingPlan(
    val partId: String,
    val positionTick: Long,
    val candidateIndex: Int,
    val languageId: Int,
    val segmentApplication: G2paBoundSyllableSegArrayApplicationPlan,
    val nasalTail: G2paBoundJapaneseNasalTailUpdatePlan
) {
    init {
        require(partId.isNotBlank())
        require(positionTick in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
        require(candidateIndex >= 0)
        require(languageId == G2paJapaneseManagerContract.LANGUAGE_ID) {
            "The recovered Japanese G2PA manager uses language ID 0."
        }
        require(segmentApplication.partId == partId)
        require(segmentApplication.positionTick == positionTick)
        require(segmentApplication.selectedCandidateIndex == candidateIndex)
        require(segmentApplication.selectedCandidateLanguageId == languageId)
        require(nasalTail.partId == partId)
        require(nasalTail.positionTick == positionTick)
    }

    val nextCursorNoteId: String?
        get() = segmentApplication.nextCursorNoteId
}
