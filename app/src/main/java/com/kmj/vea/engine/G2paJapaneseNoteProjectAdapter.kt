package com.kmj.vea.engine

import com.kmj.vea.data.VeaProject

/**
 * Successful two-sided commit: immutable VeaProject value plus the local
 * G2PA state transition that produced it.
 */
data class G2paJapaneseNoteProjectWriteCommit(
    val project: VeaProject,
    val application: G2paJapaneseNoteWriteApplication
)

/**
 * Commits the Android-owned G2PA Note text result into the editable project.
 *
 * VeaNote currently persists lyric and phoneme text but does not yet persist
 * VSM validity, language-ID, write-gate, or edited-position metadata. Those
 * richer fields remain in the G2PA state model and are not silently dropped
 * from that store by this adapter.
 */
object G2paJapaneseNoteProjectAdapter {
    fun applyTextResult(
        project: VeaProject,
        application: G2paJapaneseNoteWriteApplication
    ): VeaProject {
        val targetStates = application.updatedNotesById
        if (targetStates.isEmpty()) return project

        val found = mutableSetOf<String>()
        val updatedTracks = project.tracks.map { track ->
            track.copy(
                clips = track.clips.map { clip ->
                    clip.copy(
                        notes = clip.notes.map { note ->
                            val state = targetStates[note.id]
                            if (state == null) {
                                note
                            } else {
                                require(found.add(note.id)) {
                                    "Project contains duplicate Note ID '${note.id}'."
                                }
                                note.copy(
                                    lyric = state.snapshot.lyric,
                                    phoneme = state.snapshot.phonemes
                                )
                            }
                        }
                    )
                }
            )
        }

        val missing = targetStates.keys - found
        require(missing.isEmpty()) {
            "G2PA application Notes are missing from the project: ${missing.sorted().joinToString()}"
        }
        return project.copy(tracks = updatedTracks)
    }
}
