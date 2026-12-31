package com.kmj.vea.engine

/**
 * The exact phone-label -> uint32 category map selected by the AI Megpoid
 * native render-state initializer.
 *
 * FUN_18004be40 reads the selected context's [PROPERTY_KEY] object, copies
 * every string key and its numeric value into a native ordered map, and
 * FUN_180056d60 installs that map in the phone descriptor subsequently passed
 * to FUN_180074a50.
 *
 * This is intentionally distinct from S5ApiPhoneCategoryMap: that 14-group
 * table is a generic static compatibility/indexing view, not this model's
 * active native phone-category table.
 */
class S5MegpoidNativePhoneCategoryIndex private constructor(
    private val labelToIndex: Map<String, Int>
) {
    /** Number of exact phone labels present in the selected model table. */
    val size: Int get() = labelToIndex.size

    /** Largest native category ID stored in this map. */
    val maximumCategoryIndex: Int
        get() = labelToIndex.values.maxOrNull()
            ?: throw IllegalStateException("Native phone-category map is empty.")

    /** Width required by a one-hot category segment for this model. */
    val categoryWidth: Int get() = Math.addExact(maximumCategoryIndex, 1)

    /**
     * Validates that a caller-supplied phone descriptor uses this exact
     * model-native category axis. The descriptor width is maximum category
     * ID + 1, not the number of distinct labels in the map.
     */
    fun requireCategoryWidthMatches(descriptorCategoryWidth: Int) {
        require(descriptorCategoryWidth == categoryWidth) {
            "Phone descriptor category width $descriptorCategoryWidth does not match " +
                "the selected AI Megpoid category map width $categoryWidth " +
                "(maximum native category ID $maximumCategoryIndex)."
        }
    }

    /** Exact case-sensitive native lookup. No aliasing or punctuation filtering is applied. */
    fun resolveExact(phoneLabel: String): Int? = labelToIndex[phoneLabel]

    /** Exact case-sensitive lookup that rejects labels absent from this model. */
    fun requireExact(phoneLabel: String): Int =
        labelToIndex[phoneLabel] ?: throw IllegalArgumentException(
            "Phone label '$phoneLabel' is not present in the selected AI Megpoid native category table."
        )

    /**
     * Mirrors FUN_180074a50's string preparation and context-map lookup.
     *
     * The native function first checks its two direct-lookup pointer tables.
     * Those spellings are looked up unchanged in the model map; only a miss
     * falls back to the global alias-to-canonical table. Other spellings are
     * filtered to ASCII A-Z, a-z, and '4' before the four short-label cases
     * and the model-map lookup.
     *
     * Leading '!' remains part of the event record for the independent flag
     * output; it is not part of the category lookup key.
     */
    fun resolveNativeLabel(phoneLabel: String): Int {
        if (phoneLabel in DIRECT_LOOKUP_LABELS) {
            labelToIndex[phoneLabel]?.let { return it }
            val canonical = VsmPhoneLabelCanonicalizer.canonicalize(phoneLabel)
            S5ApiNativePhoneCategoryFallback
                .returnValueOrNullAfterLookupMiss(canonical)
                ?.let { return it }
            return labelToIndex[canonical] ?: 0
        }

        val filtered = filterNativeLookupString(phoneLabel)
        S5ApiNativePhoneCategoryFallback
            .returnValueOrNullAfterLookupMiss(filtered)
            ?.let { return it }
        return labelToIndex[filtered] ?: 0
    }

    private fun filterNativeLookupString(value: String): String = buildString(value.length) {
        for (character in value) {
            if (character in 'a'..'z' ||
                character in 'A'..'Z' ||
                character == '4') {
                append(character)
            }
        }
    }

    /** Defensive copy for diagnostics and tests. */
    fun copyLabelToIndex(): Map<String, Int> = labelToIndex.toMap()

    companion object {
        const val PROPERTY_KEY = S5MegpoidFrameModelTreeSource.NATIVE_PHONE_CATEGORY_MAP_KEY

        /**
         * Exact strings in FUN_180074a50's two direct-lookup pointer tables.
         * These are tried against the active model map before alias
         * canonicalization or the filtered fallback path.
         */
        private val DIRECT_LOOKUP_LABELS = setOf(
            "i_n", "uei", "iE_n", "yE_r", "@N", "u@N", "@U", "ia", "i`", "@`",
            "i\\", "i@U", "aI", "uaI", "y_n", "7", "iN", "iE_r", "ua_n", "iUN",
            "AN", "ei", "AU", "uAN", "a_n", "iAN", "y{_n", "u@_n", "@_n", "uo",
            "UN", "iAU", "ua", "ia+0", "iE_r+0", "yE_r+0", "ua+0", "uo+0",
            "iAU+0", "i@U+0", "uaI+0", "uei+0", "iAN+0", "iUN+0", "iE_n+0",
            "y{_n+0", "u@N+0", "u@_n+0", "ua_n+0", "uAN+0", "y|CH", "a|CH",
            "i|CH", "u|CH", "o|CH",
            "p_h", "ts\\", "s\\", "ts`", "k_h", "z`", "t_h", "ts_h",
            "ts`_h", "ts\\_h", "x", "s`", "ia+1", "iE_r+1", "yE_r+1",
            "ua+1", "uo+1", "iAU+1", "i@U+1", "uaI+1", "uei+1", "iAN+1",
            "iUN+1", "iE_n+1", "y{_n+1", "u@N+1", "u@_n+1", "ua_n+1",
            "uAN+1"
        )

        fun fromSelectedModelContext(
            selectedModelContext: S5ModelObjectTree
        ): S5MegpoidNativePhoneCategoryIndex {
            val value = selectedModelContext.findByLookupKey(PROPERTY_KEY)
                ?: throw IllegalArgumentException(
                    "Selected AI Megpoid model context is missing native phone-category map '$PROPERTY_KEY'."
                )
            val fields = (value as? S5ModelValue.ObjectValue)?.fields
                ?: throw IllegalArgumentException(
                    "Native phone-category property '$PROPERTY_KEY' must be an object."
                )
            require(fields.isNotEmpty()) {
                "Native phone-category map '$PROPERTY_KEY' must contain at least one label."
            }

            val categories = LinkedHashMap<String, Int>(fields.size)
            fields.forEach { (label, categoryValue) ->
                require(label.isNotEmpty()) {
                    "Native phone-category map contains an empty label."
                }
                val number = (categoryValue as? S5ModelValue.NumberValue)?.value
                    ?: throw IllegalArgumentException(
                        "Native phone category for '$label' must be a numeric value."
                    )
                require(number.isFinite() &&
                    number % 1.0 == 0.0 &&
                    number >= 0.0 &&
                    number <= Int.MAX_VALUE.toDouble()) {
                    "Native phone category for '$label' must be a non-negative integral int32 value."
                }
                categories[label] = number.toInt()
            }
            return S5MegpoidNativePhoneCategoryIndex(categories.toMap())
        }

        fun fromModelRoot(
            modelTreeRoot: S5ModelObjectTree,
            renderMode: Int
        ): S5MegpoidNativePhoneCategoryIndex =
            fromSelectedModelContext(
                S5MegpoidFrameModelTreeSource.selectPrimaryDescriptorContext(
                    modelTreeRoot = modelTreeRoot,
                    renderMode = renderMode
                )
            )
    }
}
