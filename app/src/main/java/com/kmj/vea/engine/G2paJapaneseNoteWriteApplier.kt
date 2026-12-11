package com.kmj.vea.engine

/**
 * Android-owned Note state used by the G2PA write adapter.
 *
 * This is deliberately a value model keyed by stable editor Note ID. It
 * contains no VSM pointer, native object layout, or Windows resource handle.
 */
data class G2paJapaneseOwnedNoteState(
    val noteId: String,
    val partId: String,
    val positionTick: Long,
    val snapshot: G2paNoteSnapshot,
    val phonemePositions: VsmNotePhonemePositionSnapshot =
        VsmNotePhonemePositionSnapshot(emptyList(), emptyList()),
    val lastSetterResultCode: Int = 0
) {
    init {
        require(noteId.isNotBlank())
        require(partId.isNotBlank())
        require(positionTick in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong())
    }
}

/**
 * Outcome of applying one request batch to Android-owned Note value states.
 *
 * The result is an app-side state transition, not a VSM native invocation.
 * Phoneme normalization parity and real VSM side effects remain unverified.
 */
data class G2paJapaneseNoteWriteApplication(
    val batch: G2paJapaneseNoteWriteBatch,
    val updatedNotesById: Map<String, G2paJapaneseOwnedNoteState>,
    val writeResults: List<G2paJapaneseNoteWriteResult>
) {
    init {
        require(writeResults.all { it.noteId in updatedNotesById }) {
            "Every setter result must target a Note in the application."
        }
        require(writeResults.groupBy { it.noteId }.all { (noteId, noteResults) ->
            updatedNotesById.getValue(noteId).lastSetterResultCode ==
                noteResults.last().nativeReturnCode
        }) {
            "Each Note's final setter result must match its last operation."
        }
    }

    val allWritesSucceeded: Boolean
        get() = writeResults.all { it.succeeded }

    /** Always false until the actual VSM setters and storage normalizer are used. */
    val nativeParityVerified: Boolean
        get() = false

    val finalSnapshotsByNoteId: Map<String, G2paNoteSnapshot>
        get() = updatedNotesById.mapValues { it.value.snapshot }
}

/**
 * Applies a Japanese G2PA write batch to an isolated Android-owned Note map.
 *
 * Request order is preserved exactly:
 * - each segment update performs lyric write before phoneme write;
 * - all segment updates precede Japanese nasal-tail updates.
 *
 * A blocked or empty phoneme write stores its known setter result code but
 * leaves phoneme text, validity and language unchanged. A successful
 * non-empty phoneme write stores the requested string verbatim. This last
 * behavior is only an app-side representation: FUN_1801341A0's VSM string
 * normalization has not been ported and therefore native parity is false.
 */
object G2paJapaneseNoteWriteApplier {
    fun apply(
        batch: G2paJapaneseNoteWriteBatch,
        currentNotesById: Map<String, G2paJapaneseOwnedNoteState>
    ): G2paJapaneseNoteWriteApplication {
        val allRequests = batch.orderedWrites
        val requiredNoteIds = allRequests.map { it.noteId }.distinct()

        // Validate all target identities before applying any value transition.
        requiredNoteIds.forEach { noteId ->
            val current = currentNotesById[noteId]
                ?: throw IllegalArgumentException("Missing Android-owned Note state: $noteId")
            require(current.partId == batch.partId) {
                "Note '$noteId' belongs to a different MidiPart."
            }
            require(current.positionTick == batch.positionTick) {
                "Note '$noteId' belongs to a different raw posTick chain."
            }
        }

        val working = currentNotesById.toMutableMap()
        val results = mutableListOf<G2paJapaneseNoteWriteResult>()

        allRequests.forEach { request ->
            var current = working.getValue(request.noteId)

            request.lyricWrite?.let { lyricWrite ->
                val updated = current.copy(
                    snapshot = current.snapshot.copy(lyric = lyricWrite.lyric),
                    lastSetterResultCode = 0
                )
                working[request.noteId] = updated
                current = updated
                results += localResult(
                    request = request,
                    field = G2paJapaneseNoteWriteField.LYRIC,
                    code = 0
                )
            }

            request.phonemeWrite?.let { phonemeWrite ->
                val code = when {
                    current.snapshot.phonemeWriteBlocked -> 9
                    phonemeWrite.phonemes.isEmpty() -> 0x36
                    else -> 0
                }

                val updated = if (code == 0) {
                    current.copy(
                        snapshot = current.snapshot.copy(
                            phonemes = phonemeWrite.phonemes,
                            phonemesValid = phonemeWrite.phonemesValid,
                            languageId = phonemeWrite.languageId
                        ),
                        phonemePositions = clearEditedPositionOverrides(
                            current.phonemePositions,
                            phonemeWrite
                        ),
                        lastSetterResultCode = code
                    )
                } else {
                    current.copy(lastSetterResultCode = code)
                }
                working[request.noteId] = updated
                results += localResult(
                    request = request,
                    field = G2paJapaneseNoteWriteField.PHONEMES,
                    code = code
                )
            }
        }

        val updatedTargetStates = requiredNoteIds.associateWith { working.getValue(it) }
        return G2paJapaneseNoteWriteApplication(
            batch = batch,
            updatedNotesById = updatedTargetStates,
            writeResults = results
        )
    }

    private fun clearEditedPositionOverrides(
        positions: VsmNotePhonemePositionSnapshot,
        write: G2paJapanesePhonemeWriteRequest
    ): VsmNotePhonemePositionSnapshot {
        val overrides = positions.editedOverrides.sortedBy { it.index }
        val retained = when {
            write.resetsAllEditedPhonemePositions -> emptyList()
            write.resetsFirstEditedPhonemePosition && write.resetsLastEditedPhonemePosition ->
                overrides.drop(1).dropLast(1)
            write.resetsFirstEditedPhonemePosition -> overrides.drop(1)
            write.resetsLastEditedPhonemePosition -> overrides.dropLast(1)
            else -> positions.editedOverrides
        }
        return if (retained == positions.editedOverrides) {
            positions
        } else {
            positions.copy(editedOverrides = retained)
        }
    }

    private fun localResult(
        request: G2paJapaneseNoteWriteRequest,
        field: G2paJapaneseNoteWriteField,
        code: Int
    ) = G2paJapaneseNoteWriteResult(
        noteId = request.noteId,
        stage = request.stage,
        writeField = field,
        nativeReturnCode = code,
        origin = G2paJapaneseNoteWriteResultOrigin.LOCAL_STATE_APPLICATION
    )
}
