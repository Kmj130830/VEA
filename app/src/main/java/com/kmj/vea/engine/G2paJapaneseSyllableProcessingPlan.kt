package com.kmj.vea.engine

/**
 * Ordered read-only plan for the Japanese G2PA segment and nasal-tail stages.
 *
 * The segment plan preserves the explicitly selected candidate index and
 * full 32-bit language ID. VSM exposes both candidate and Note language IDs
 * as 32-bit values; the numeric Japanese ID is not hard-coded here. The tail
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
