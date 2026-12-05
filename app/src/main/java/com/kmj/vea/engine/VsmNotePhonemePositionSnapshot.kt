package com.kmj.vea.engine

/**
 * One sparse edited-position override stored by the VSM Note's balanced
 * override tree. It is not an element of a second flat position array.
 *
 * The recovered helpers use the tree key as a phoneme-position index and
 * the tree value as a 32-bit replacement value.
 */
data class VsmEditedPhonemePositionOverride(
    val index: Int,
    val rawValueU32: Long
) {
    init {
        require(index >= 0) { "Phoneme-position override index cannot be negative." }
        require(VsmNotePhonemePositionSnapshot.isUnsignedU32(rawValueU32)) {
            "Edited phoneme-position override must fit an unsigned 32-bit value."
        }
    }
}

/**
 * One position resolved from a VSM Note into the sequence/render timebase.
 *
 * The index and note-relative uint32 tick offset are retained alongside the
 * absolute sequence tick and rounded output sample so later phone-label
 * association can be validated without losing the source coordinates.
 */
data class VsmResolvedPhonemePosition(
    val index: Int,
    val offsetTicksU32: Long,
    val absoluteTick: Long,
    val sampleIndex: Long
) {
    init {
        require(index >= 0) { "Phoneme-position index cannot be negative." }
        require(VsmNotePhonemePositionSnapshot.isUnsignedU32(offsetTicksU32)) {
            "Resolved phoneme offset must fit an unsigned 32-bit value."
        }
    }
}

/**
 * Lossless app-owned snapshot of a VSM Note's original phoneme-position
 * vector and its sparse edited-position override tree.
 *
 * Static VSM analysis establishes:
 * - original positions are uint32 entries at Note +0xD0..+0xD8;
 * - sparse overrides are stored in a balanced tree rooted at Note +0xE8;
 * - each override maps a position index to a uint32 replacement value;
 * - the exported edited-position view is materialized by walking the original
 *   vector and applying eligible overrides, not by reading a second flat
 *   edited-position array.
 *
 * Whether an override is currently eligible also depends on the Note's
 * associated MIDI part / DSE manager state. This snapshot preserves the
 * sparse stored overrides and does not pretend to calculate the effective
 * view without that runtime state.
 *
 * Raw values are unsigned tick offsets relative to the owning Note's
 * `posTick`. Absolute sequence position is `notePosTick + offsetTicks`.
 * Conversion to seconds and samples must go through the sequence Tempo Map
 * and the active render sample rate; a raw offset is not an absolute tick or
 * a sample index.
 *
 * Long is used as an unsigned-preserving carrier for Kotlin/Java callers:
 * every raw value must be in 0..0xFFFF_FFFF.
 */
data class VsmNotePhonemePositionSnapshot(
    val originalRawU32: List<Long>,
    val editedOverrides: List<VsmEditedPhonemePositionOverride>
) {
    init {
        require(originalRawU32.all(::isUnsignedU32)) {
            "Original phoneme positions must be preserved as unsigned 32-bit values."
        }
        require(editedOverrides.map { it.index }.distinct().size == editedOverrides.size) {
            "A Note can contain at most one stored override per phoneme-position index."
        }
    }

    val originalCount: Int
        get() = originalRawU32.size

    fun originalPositionRaw(index: Int): Long = originalRawU32[index]

    /**
     * Converts one original Note-relative offset into an absolute sequence
     * tick. This does not apply any sparse edited-position override.
     */
    fun originalPositionAbsoluteTick(notePositionTick: Long, index: Int): Long =
        absoluteSequenceTick(notePositionTick, originalPositionRaw(index))

    /**
     * Converts a stored override into an absolute sequence tick without
     * deciding whether VSM's MIDI Part / DSE state makes it render-effective.
     * Returns null when the index has no stored override.
     */
    fun editedOverrideAbsoluteTick(notePositionTick: Long, index: Int): Long? =
        editedOverrideAt(index)?.let { absoluteSequenceTick(notePositionTick, it.rawValueU32) }

    /**
     * Converts an original Note-relative phoneme position directly to the
     * rounded render sample index. The VSM tempo map is authoritative for
     * tick-to-time conversion; this method does not apply edited overrides.
     */
    fun originalPositionSample(
        notePositionTick: Long,
        index: Int,
        tempoMap: VsmTempoMap,
        sampleRate: Int = VsmTempoMap.DEFAULT_SAMPLE_RATE
    ): Long = tempoMap.sampleAt(
        originalPositionAbsoluteTick(notePositionTick, index),
        sampleRate
    )

    /**
     * Converts a stored sparse override to a rounded sample index. This
     * exposes the stored value only; MIDI Part / DSE eligibility remains
     * the caller's responsibility.
     */
    fun editedOverrideSample(
        notePositionTick: Long,
        index: Int,
        tempoMap: VsmTempoMap,
        sampleRate: Int = VsmTempoMap.DEFAULT_SAMPLE_RATE
    ): Long? = editedOverrideAbsoluteTick(notePositionTick, index)?.let { absoluteTick ->
        tempoMap.sampleAt(absoluteTick, sampleRate)
    }

    /**
     * Returns the position that VSM exposes at [index].
     *
     * FUN_180135590/FUN_1801356b0 use a stored sparse override only when
     * the owning Note's MIDI Part / manager edit-state predicate succeeds
     * (the recovered manager state equals 2). The caller must supply that
     * predicate result; this snapshot does not infer runtime manager state.
     */
    fun effectivePositionRawU32(index: Int, overridesEligible: Boolean): Long {
        val original = originalPositionRaw(index)
        return if (overridesEligible) {
            editedOverrideAt(index)?.rawValueU32 ?: original
        } else {
            original
        }
    }

    /**
     * Materializes VSM's effective position view: one output value per
     * original-vector index, preserving order. Tree entries beyond the
     * original vector are not appended to the view.
     */
    fun effectivePositionsRawU32(overridesEligible: Boolean): List<Long> =
        originalRawU32.indices.map { index ->
            effectivePositionRawU32(index, overridesEligible)
        }

    /**
     * Resolves the effective Note-relative offsets into the absolute
     * sequence tick and rounded output sample timebase.
     *
     * The returned list deliberately retains position indices. It does not
     * assume that an index corresponds to a phone token or that these values
     * are interval starts/ends; that G2PA-to-S5API association is a separate
     * unresolved contract.
     */
    fun resolveEffectivePositions(
        notePositionTick: Long,
        overridesEligible: Boolean,
        tempoMap: VsmTempoMap,
        sampleRate: Int = VsmTempoMap.DEFAULT_SAMPLE_RATE
    ): List<VsmResolvedPhonemePosition> =
        effectivePositionsRawU32(overridesEligible).mapIndexed { index, offsetTicks ->
            val absoluteTick = absoluteSequenceTick(notePositionTick, offsetTicks)
            VsmResolvedPhonemePosition(
                index = index,
                offsetTicksU32 = offsetTicks,
                absoluteTick = absoluteTick,
                sampleIndex = tempoMap.sampleAt(absoluteTick, sampleRate)
            )
        }

    fun editedOverrideAt(index: Int): VsmEditedPhonemePositionOverride? =
        editedOverrides.firstOrNull { it.index == index }

    fun copyOriginalRawU32(): LongArray = originalRawU32.toLongArray()

    companion object {
        const val MAX_UNSIGNED_U32: Long = 0xFFFF_FFFFL

        fun isUnsignedU32(value: Long): Boolean =
            value in 0L..MAX_UNSIGNED_U32

        /**
         * Note-relative VSM offsets are uint32 values, while the sequence
         * tick domain is represented by signed Long. Fail on overflow rather
         * than wrapping to an unrelated sequence position.
         */
        fun absoluteSequenceTick(notePositionTick: Long, offsetTicksU32: Long): Long {
            require(isUnsignedU32(offsetTicksU32)) {
                "Note-relative phoneme offset must fit an unsigned 32-bit value."
            }
            return Math.addExact(notePositionTick, offsetTicksU32)
        }
    }
}
