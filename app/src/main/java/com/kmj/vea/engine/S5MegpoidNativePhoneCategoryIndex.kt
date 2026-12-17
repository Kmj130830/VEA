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

    /** Exact case-sensitive native lookup. No aliasing or punctuation filtering is applied. */
    fun resolveExact(phoneLabel: String): Int? = labelToIndex[phoneLabel]

    /** Exact case-sensitive lookup that rejects labels absent from this model. */
    fun requireExact(phoneLabel: String): Int =
        labelToIndex[phoneLabel] ?: throw IllegalArgumentException(
            "Phone label '$phoneLabel' is not present in the selected AI Megpoid native category table."
        )

    /** Defensive copy for diagnostics and tests. */
    fun copyLabelToIndex(): Map<String, Int> = labelToIndex.toMap()

    companion object {
        const val PROPERTY_KEY = S5MegpoidFrameModelTreeSource.NATIVE_PHONE_CATEGORY_MAP_KEY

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
