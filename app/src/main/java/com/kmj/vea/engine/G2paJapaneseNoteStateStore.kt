package com.kmj.vea.engine

/**
 * Thread-safe in-memory owner for the Android G2PA Note value states.
 *
 * This store is intentionally independent of VSM's Windows object graph. It
 * provides atomic local state transitions while the portable G2PA and
 * phoneme-storage implementations are being completed.
 */
class G2paJapaneseNoteStateStore(
    initialNotes: Collection<G2paJapaneseOwnedNoteState> = emptyList()
) {
    private val lock = Any()
    private val notesById = LinkedHashMap<String, G2paJapaneseOwnedNoteState>()

    init {
        initialNotes.forEach { note ->
            require(notesById.put(note.noteId, deepCopy(note)) == null) {
                "Duplicate Android-owned Note ID: ${note.noteId}"
            }
        }
    }

    fun get(noteId: String): G2paJapaneseOwnedNoteState? = synchronized(lock) {
        notesById[noteId]?.let(::deepCopy)
    }

    fun snapshot(): Map<String, G2paJapaneseOwnedNoteState> = synchronized(lock) {
        notesById.mapValues { deepCopy(it.value) }
    }

    /**
     * Replaces one app-owned Note value after an editor-side change or a
     * freshly read platform snapshot. The Note identity and part ownership
     * remain explicit; no native pointer is retained.
     */
    fun upsert(note: G2paJapaneseOwnedNoteState) = synchronized(lock) {
        notesById[note.noteId] = deepCopy(note)
    }

    fun remove(noteId: String): Boolean = synchronized(lock) {
        notesById.remove(noteId) != null
    }

    /**
     * Applies an entire segment-plus-tail batch atomically to the owned map.
     *
     * Target Notes are validated before the applier returns. If validation
     * fails, the internal map remains unchanged.
     */
    fun apply(batch: G2paJapaneseNoteWriteBatch): G2paJapaneseNoteWriteApplication =
        synchronized(lock) {
            val application = G2paJapaneseNoteWriteApplier.apply(
                batch = batch,
                currentNotesById = notesById
            )
            application.updatedNotesById.forEach { (noteId, state) ->
                notesById[noteId] = deepCopy(state)
            }
            application
        }

    /**
     * Applies a batch to the owned Note states and commits its lyric/phoneme
     * text into an immutable project value as one synchronized operation.
     *
     * Project validation happens before the store changes. If a target Note
     * is missing or duplicated in the project, neither side is committed.
     * The returned project can then be persisted by ProjectStore.
     */
    fun applyToProject(
        batch: G2paJapaneseNoteWriteBatch,
        project: com.kmj.vea.data.VeaProject
    ): G2paJapaneseNoteProjectWriteCommit = synchronized(lock) {
        val application = G2paJapaneseNoteWriteApplier.apply(
            batch = batch,
            currentNotesById = notesById
        )
        val updatedProject = G2paJapaneseNoteProjectAdapter.applyTextResult(
            project = project,
            application = application
        )
        application.updatedNotesById.forEach { (noteId, state) ->
            notesById[noteId] = deepCopy(state)
        }
        G2paJapaneseNoteProjectWriteCommit(
            project = updatedProject,
            application = application
        )
    }

    private fun deepCopy(
        state: G2paJapaneseOwnedNoteState
    ): G2paJapaneseOwnedNoteState = state.copy(
        phonemePositions = state.phonemePositions.copy(
            originalRawU32 = state.phonemePositions.originalRawU32.toList(),
            editedOverrides = state.phonemePositions.editedOverrides.map { it.copy() }
        )
    )

    companion object {
        /**
         * Seeds an app-owned store from one concrete same-Part/same-posTick
         * cursor chain. Position vectors are injected separately because the
         * chain snapshot intentionally contains only the recovered G2PA Note
         * text, validity, gate, and language fields.
         */
        fun fromCursorChain(
            chain: G2paNoteCursorChain,
            phonemePositionsByNoteId: Map<String, VsmNotePhonemePositionSnapshot> = emptyMap()
        ): G2paJapaneseNoteStateStore {
            val chainNoteIds = chain.nodes.map { it.noteId }.toSet()
            require(phonemePositionsByNoteId.keys.all { it in chainNoteIds }) {
                "Phoneme-position snapshots must belong to Notes in this cursor chain."
            }
            return G2paJapaneseNoteStateStore(
                chain.nodes.map { node ->
                    G2paJapaneseOwnedNoteState(
                        noteId = node.noteId,
                        partId = chain.partId,
                        positionTick = chain.positionTick,
                        snapshot = node.snapshot,
                        phonemePositions = phonemePositionsByNoteId[node.noteId]
                            ?: VsmNotePhonemePositionSnapshot(emptyList(), emptyList())
                    )
                }
            )
        }
    }
}
