package com.kmj.vea.engine

import com.kmj.vea.data.VeaProject
import com.kmj.vea.data.VeaTrack
import kotlin.math.floor

/**
 * Portable, app-owned render timing format.
 *
 * The 44.1 kHz VSM path recovered from the desktop editor renders 256-sample
 * blocks. This class models that scheduling boundary without reproducing the
 * desktop process's pointer-bearing 24-byte event records or its private ABI.
 */
data class VsmRenderFormat(
    val sampleRate: Int = 44_100,
    val chunkSamples: Int = 256,
    val ticksPerQuarter: Int = 480
) {
    init {
        require(sampleRate in 8_000..192_000) { "Unsupported render sample rate." }
        require(chunkSamples > 0) { "Chunk size must be positive." }
        require(ticksPerQuarter > 0) { "Ticks per quarter note must be positive." }
    }
}

/**
 * A portable VEA note interval expressed in seconds.
 *
 * This mirrors only the recovered temporal pair boundary. It is not the
 * vendor's seven-double feature row, because the five category-key fields
 * and their source mapping are still being traced.
 */
data class VsmEventInterval(
    val startSeconds: Double,
    val endSeconds: Double
) {
    init {
        require(startSeconds.isFinite() && endSeconds.isFinite())
        require(startSeconds >= 0.0 && endSeconds > startSeconds)
    }

    val durationSeconds: Double
        get() = endSeconds - startSeconds
}

/**
 * A note-relative pitch control point mapped onto the absolute render-sample
 * timeline. [tick] remains relative to its owning note; [absoluteSample] is
 * calculated with the same tempo/sample rounding used for note boundaries.
 */
data class VsmScheduledPitchPoint(
    val tick: Int,
    val absoluteSample: Long,
    val cents: Int
) {
    init {
        require(tick >= 0)
        require(absoluteSample >= 0L)
    }
}

/**
 * A note-start event in VEA's portable event model.
 *
 * This is not the VSM native staging-record layout. Lyric and phoneme strings
 * are preserved as editor data; vendor phoneme encoding is a later stage.
 */
data class VsmScheduledNote(
    val trackId: String,
    val clipId: String,
    val noteId: String,
    val absoluteStartTick: Long,
    val durationTicks: Long,
    val absoluteStartSample: Long,
    val frameOffsetInChunk: Int,
    val pitch: Int,
    val durationSamples: Long,
    val sampleRate: Int,
    val lyric: String,
    val phoneme: String,
    /** Note-relative pitch curve, preserved on the absolute render timeline. */
    val pitchPoints: List<VsmScheduledPitchPoint> = emptyList()
) {
    /**
     * Ordered lyric units using the VSM-observed ASCII-space delimiter.
     * This is lexical segmentation only; it is not Yamaha phoneme conversion.
     */
    val lyricTokens: List<String>
        get() = VsmLyricTokenizer.tokenize(lyric)

    /** App-owned interval in seconds, derived from the scheduled sample range. */
    val interval: VsmEventInterval
        get() {
            val start = absoluteStartSample.toDouble() / sampleRate.toDouble()
            val end = (absoluteStartSample + durationSamples).toDouble() / sampleRate.toDouble()
            return VsmEventInterval(start, end)
        }

    /**
     * Creates the lossless native DirectPitches value view for this scheduled
     * note. The returned snapshot retains note-relative ticks and float32
     * cents values; frame expansion is performed later with an explicit
     * tempo map and render-origin tick.
     */
    fun directPitchCurveSnapshot(): VsmNoteFrameCurveSnapshot =
        VsmNoteFrameCurveSnapshot.fromScheduledPitchPoints(pitchPoints)

    init {
        require(absoluteStartTick >= 0L)
        require(durationTicks > 0L)
        require(absoluteStartSample >= 0L)
        require(frameOffsetInChunk >= 0)
        require(pitch in 0..127)
        require(durationSamples > 0L)
        require(sampleRate in 8_000..192_000)
        require(absoluteStartSample <= Long.MAX_VALUE - durationSamples)
        val noteEndSample = absoluteStartSample + durationSamples
        require(pitchPoints.all {
            it.tick.toLong() <= durationTicks &&
                it.absoluteSample in absoluteStartSample..noteEndSample
        }) {
            "Scheduled pitch points must remain inside their owning note interval."
        }
        require(pitchPoints.zipWithNext().all { (left, right) ->
            left.tick < right.tick && left.absoluteSample <= right.absoluteSample
        }) {
            "Scheduled pitch points must be ordered by note-relative tick and render sample."
        }
    }
}

/**
 * One sequential render block. renderSampleCount is fixed to the backend
 * chunk size; validSampleCount indicates how much of the final block belongs
 * to the project before zero-padding.
 */
data class VsmInputChunk(
    val index: Int,
    val startSample: Long,
    val renderSampleCount: Int,
    val validSampleCount: Int,
    val noteStarts: List<VsmScheduledNote>
) {
    init {
        require(index >= 0)
        require(startSample >= 0L)
        require(renderSampleCount > 0)
        require(validSampleCount in 1..renderSampleCount)
        require(noteStarts.all { it.frameOffsetInChunk in 0 until renderSampleCount })
    }
}

data class VsmRenderSchedule(
    val sampleRate: Int,
    val chunkSamples: Int,
    val totalSampleCount: Long,
    val chunks: List<VsmInputChunk>
) {
    init {
        require(sampleRate > 0)
        require(chunkSamples > 0)
        require(totalSampleCount >= 0L)
        require(chunks.all { it.renderSampleCount == chunkSamples })
    }
}

/**
 * Converts one VEA vocal track into a deterministic sequence of 256-sample
 * input chunks. The result is an app-side timeline only: it does not encode
 * Yamaha's private event strings, call a native voice-engine vtable, or
 * perform note-to-phoneme conversion.
 *
 * VEA currently has a constant project BPM and 480 ticks per quarter note.
 * Tempo automation, vibrato objects, MIDI controllers and pitch-expression
 * serialization are intentionally not guessed here.
 */
object VsmMidiInputScheduler {
    private const val MAX_CHUNKS = 1_000_000

    private data class PendingNote(
        val chunkIndex: Int,
        val event: VsmScheduledNote,
        val sourceOrder: Int
    )

    fun schedule(
        project: VeaProject,
        track: VeaTrack,
        format: VsmRenderFormat = VsmRenderFormat()
    ): VsmRenderSchedule {
        require(project.bpm in 1..1_000) { "Project BPM must be positive." }
        require(project.numerator in 1..32) { "Invalid time-signature numerator." }
        require(project.denominator in 1..32) { "Invalid time-signature denominator." }

        val ticksPerBar = (
            format.ticksPerQuarter.toLong() *
                project.numerator.toLong() * 4L /
                project.denominator.toLong()
            )
        require(ticksPerBar > 0L) { "Time signature produced an empty bar." }

        val pending = ArrayList<PendingNote>()
        var totalSampleCount = 0L
        var sourceOrder = 0

        for (clip in track.clips) {
            require(clip.startBar >= 1) {
                "Clip '${clip.id}' has a start bar before bar 1."
            }
            val clipStartTick = (clip.startBar.toLong() - 1L) * ticksPerBar

            for (note in clip.notes) {
                require(note.startTick >= 0) {
                    "Note '${note.id}' has a negative start tick."
                }
                require(note.lengthTick > 0) {
                    "Note '${note.id}' must have a positive duration."
                }
                require(note.pitch in 0..127) {
                    "Note '${note.id}' pitch must be in the MIDI range 0..127."
                }

                val absoluteStartTick = clipStartTick + note.startTick.toLong()
                val absoluteEndTick = absoluteStartTick + note.lengthTick.toLong()
                val startSample = ticksToSamples(absoluteStartTick, project.bpm, format)
                val endSample = ticksToSamples(absoluteEndTick, project.bpm, format)
                val durationSamples = endSample - startSample
                require(durationSamples > 0L) {
                    "Note '${note.id}' is shorter than one sample at the selected tempo."
                }
                val sourcePitchPoints = note.pitchPoints.sortedBy { it.tick }
                require(sourcePitchPoints.all { it.tick in 0..note.lengthTick }) {
                    "Note '${note.id}' has a pitch point outside its note-relative tick range."
                }
                require(sourcePitchPoints.map { it.tick }.distinct().size == sourcePitchPoints.size) {
                    "Note '${note.id}' has multiple pitch points at the same note-relative tick."
                }
                val scheduledPitchPoints = sourcePitchPoints.map { point ->
                    val absolutePointTick = Math.addExact(
                        absoluteStartTick,
                        point.tick.toLong()
                    )
                    VsmScheduledPitchPoint(
                        tick = point.tick,
                        absoluteSample = ticksToSamples(
                            absolutePointTick,
                            project.bpm,
                            format
                        ),
                        cents = point.cents
                    )
                }

                val chunkIndexLong = startSample / format.chunkSamples.toLong()
                require(chunkIndexLong <= Int.MAX_VALUE.toLong()) {
                    "Note '${note.id}' starts beyond the supported chunk index range."
                }
                val chunkIndex = chunkIndexLong.toInt()
                val frameOffset = (startSample % format.chunkSamples.toLong()).toInt()

                pending += PendingNote(
                    chunkIndex = chunkIndex,
                    event = VsmScheduledNote(
                        trackId = track.id,
                        clipId = clip.id,
                        noteId = note.id,
                        absoluteStartTick = absoluteStartTick,
                        durationTicks = note.lengthTick.toLong(),
                        absoluteStartSample = startSample,
                        frameOffsetInChunk = frameOffset,
                        pitch = note.pitch,
                        durationSamples = durationSamples,
                        sampleRate = format.sampleRate,
                        lyric = note.lyric,
                        phoneme = note.phoneme,
                        pitchPoints = scheduledPitchPoints
                    ),
                    sourceOrder = sourceOrder++
                )
                totalSampleCount = maxOf(totalSampleCount, endSample)
            }
        }

        if (totalSampleCount == 0L) {
            return VsmRenderSchedule(
                sampleRate = format.sampleRate,
                chunkSamples = format.chunkSamples,
                totalSampleCount = 0L,
                chunks = emptyList()
            )
        }

        val chunkCountLong = (totalSampleCount - 1L) / format.chunkSamples.toLong() + 1L
        require(chunkCountLong <= MAX_CHUNKS.toLong()) {
            "Render schedule exceeds the $MAX_CHUNKS-chunk safety limit."
        }
        val chunkCount = chunkCountLong.toInt()

        // Keep event ordering deterministic for events that land on the same
        // sample. This is VEA's ordering rule, not a claim about the private
        // desktop VSM record comparator.
        val eventsByChunk = pending
            .sortedWith(
                compareBy<PendingNote> { it.chunkIndex }
                    .thenBy { it.event.frameOffsetInChunk }
                    .thenBy { it.sourceOrder }
            )
            .groupBy { it.chunkIndex }

        val chunks = List(chunkCount) { index ->
            val startSample = index.toLong() * format.chunkSamples.toLong()
            val validSamples = minOf(
                format.chunkSamples.toLong(),
                totalSampleCount - startSample
            ).toInt()
            VsmInputChunk(
                index = index,
                startSample = startSample,
                renderSampleCount = format.chunkSamples,
                validSampleCount = validSamples,
                noteStarts = eventsByChunk[index].orEmpty().map { it.event }
            )
        }

        return VsmRenderSchedule(
            sampleRate = format.sampleRate,
            chunkSamples = format.chunkSamples,
            totalSampleCount = totalSampleCount,
            chunks = chunks
        )
    }

    private fun ticksToSamples(
        ticks: Long,
        bpm: Int,
        format: VsmRenderFormat
    ): Long {
        require(ticks >= 0L)
        val samples = ticks.toDouble() * format.sampleRate.toDouble() * 60.0 /
            (bpm.toDouble() * format.ticksPerQuarter.toDouble())
        require(samples.isFinite() && samples <= Long.MAX_VALUE.toDouble()) {
            "Tick position exceeds the supported audio timeline."
        }
        // Matches the desktop VSM path's observed nearest-frame rounding:
        // floor(framePosition + 0.5).
        return floor(samples + 0.5).toLong()
    }
}
