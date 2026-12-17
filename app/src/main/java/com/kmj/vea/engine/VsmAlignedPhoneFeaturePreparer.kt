package com.kmj.vea.engine

data class VsmAlignedPhoneFeature(
    val event: VsmPhoneEvent,
    val normalizedDuration: Float,
    val categoryIndex: Int,
    val hasLeadingBang: Boolean
) {
    /** Compatibility view for code displaying only the four explicit overrides. */
    val fixedCategoryIndex: Int?
        get() = S5ApiPhoneCategorySpecialCases.fixedIndexOrNull(event)
}

/** Prepares already aligned phones; it never invents per-phone timing. */
object VsmAlignedPhoneFeaturePreparer {
    fun prepare(
        source: List<VsmPhoneEvent>,
        minimumPhoneSeconds: Float,
        maximumPhoneSeconds: Float
    ): List<VsmAlignedPhoneFeature> {
        val preprocessed = VsmPhoneEventPreprocessor.preprocess(source)
        val canonical = VsmPhoneLabelCanonicalizer.canonicalize(preprocessed)
        return canonical.map { event ->
            VsmAlignedPhoneFeature(
                event = event,
                normalizedDuration = S5ApiPhoneDurationFeature.encode(
                    event = event,
                    minimumSeconds = minimumPhoneSeconds,
                    maximumSeconds = maximumPhoneSeconds
                ),
                categoryIndex = S5ApiPhoneCategoryMap.resolve(event.phoneLabel),
                hasLeadingBang = event.phoneLabel.firstOrNull() == '!'
            )
        }
    }

    /**
     * Builds renderer-facing rows with the selected AI Megpoid model's
     * per-label category IDs. Unlike [prepare], this path does not canonicalize
     * event labels before lookup: FUN_180074a50 gives direct-table labels an
     * exact model-map lookup before applying its global alias fallback.
     */
    fun prepareWithNativeCategoryIndex(
        source: List<VsmPhoneEvent>,
        minimumPhoneSeconds: Float,
        maximumPhoneSeconds: Float,
        nativeCategoryIndex: S5MegpoidNativePhoneCategoryIndex
    ): List<VsmAlignedPhoneFeature> {
        val preprocessed = VsmPhoneEventPreprocessor.preprocess(source)
        return preprocessed.map { event ->
            VsmAlignedPhoneFeature(
                event = event,
                normalizedDuration = S5ApiPhoneDurationFeature.encode(
                    event = event,
                    minimumSeconds = minimumPhoneSeconds,
                    maximumSeconds = maximumPhoneSeconds
                ),
                categoryIndex = nativeCategoryIndex.resolveNativeLabel(event.phoneLabel),
                hasLeadingBang = event.phoneLabel.firstOrNull() == '!'
            )
        }
    }
}
