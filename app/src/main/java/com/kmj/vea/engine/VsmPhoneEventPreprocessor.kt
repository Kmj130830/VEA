package com.kmj.vea.engine

/**
 * One phone-aligned event at the S5API input boundary.
 *
 * Func_417eec3e consumes 0x28-byte caller records. It converts each record
 * into a separate 0x38-byte event row (interval, owned phone label and
 * opaque uint32) and a 0x58-byte working row. This portable event keeps the
 * source float at +0x10, raw bytes at +0x14/+0x15, and uint32 at +0x20
 * without assigning undocumented semantics to them. The source label starts
 * at +0x16 and becomes an owned string. These Kotlin fields are not a packed
 * native ABI structure; they are a lossless semantic representation of the
 * fields observed in the conversion path. In particular, the source float
 * remains float32 here: widening to double occurs only in the native adapter's
 * separate working-row layout, not in this portable event model.
 */
data class VsmPhoneEvent(
    val startSeconds: Double,
    val endSeconds: Double,
    val phoneLabel: String,
    val opaqueSourceU32: Int,
    /**
     * Raw float32 field copied from +0x10 of the 0x28-byte caller record.
     * It is widened in the 0x58-byte working row, expanded by
     * FUN_1800782e0, and consumed as the Gaussian pitch-grid centre frequency.
     * The value therefore represents fundamental frequency in Hz.
     *
     * The original source-oriented name is retained for compatibility with
     * existing event construction sites.
     */
    val opaqueSourceF32: Float = 0f,
    /** Raw byte copied from source record offset +0x14; meaning unresolved. */
    val opaqueSourceU8At14: Int = 0,
    /** Raw byte copied from source record offset +0x15; meaning unresolved. */
    val opaqueSourceU8At15: Int = 0
) {
    init {
        require(startSeconds.isFinite() && endSeconds.isFinite()) {
            "Phone event times must be finite."
        }
        require(phoneLabel.isNotEmpty()) { "Phone label must not be empty." }
        require(opaqueSourceF32.isFinite()) {
            "The preserved source float at +0x10 must be finite."
        }
        require(opaqueSourceU8At14 in 0..0xFF && opaqueSourceU8At15 in 0..0xFF) {
            "Preserved source bytes at +0x14 and +0x15 must fit in unsigned bytes."
        }
    }

    /** Resolved semantic view of the source +0x10 field, in hertz. */
    val fundamentalFrequencyHz: Float
        get() = opaqueSourceF32

    val durationSeconds: Double
        get() = endSeconds - startSeconds

    /** Canonical string alias used before the context-specific numeric lookup. */
    val canonicalPhoneLabel: String
        get() = VsmPhoneLabelCanonicalizer.canonicalize(phoneLabel)
}

/**
 * Ports the confirmed three-step preprocessing path:
 * FUN_180007740 -> FUN_180007a90 -> FUN_180007ec0.
 *
 * This works on already phone-aligned events. It does not perform G2P,
 * assign phone IDs, or split a note-level phoneme display string.
 */
object VsmPhoneEventPreprocessor {
    // This is the exact float32 0.001f value promoted to double by the native
    // comparison in FUN_180007ec0.
    private const val MIN_INTERVAL_SECONDS = 0.0010000000474974513

    fun preprocess(source: List<VsmPhoneEvent>): List<VsmPhoneEvent> {
        if (source.isEmpty()) return emptyList()

        val breakNormalized = normalizeBreakEvents(source)
        if (breakNormalized.isEmpty()) return emptyList()

        val originalFinalEnd = breakNormalized.last().endSeconds

        // FUN_180007a90 removes exact "-" labels, then assigns each retained
        // event the start position of the next retained event. The last retained
        // event inherits the end of the final pre-filter row.
        val withoutRestMarkers = breakNormalized.filterNot { it.phoneLabel == "-" }
        if (withoutRestMarkers.isEmpty()) return emptyList()

        val endpointAdjusted = withoutRestMarkers.mapIndexed { index, event ->
            val nextEnd = withoutRestMarkers.getOrNull(index + 1)
                ?.startSeconds
                ?: originalFinalEnd
            event.copy(
                endSeconds = nextEnd
            )
        }

        // FUN_180007ec0 retains intervals whose duration is >= float32(0.001).
        return endpointAdjusted.filter {
            it.durationSeconds >= MIN_INTERVAL_SECONDS
        }
    }

    private fun normalizeBreakEvents(source: List<VsmPhoneEvent>): List<VsmPhoneEvent> {
        val result = ArrayList<VsmPhoneEvent>(source.size)
        for (event in source) {
            if (event.phoneLabel != "br") {
                result += event
                continue
            }

            if (result.isEmpty()) {
                // A leading break is materialized as an explicit silence row.
                result += event.copy(phoneLabel = "sil")
                continue
            }

            val previous = result.last()
            if (previous.phoneLabel == "sil") {
                // Consecutive break after silence extends the existing silence.
                result[result.lastIndex] = previous.copy(
                    endSeconds = event.endSeconds
                )
            } else {
                result += event.copy(phoneLabel = "sil")
            }
        }
        return result
    }
}
