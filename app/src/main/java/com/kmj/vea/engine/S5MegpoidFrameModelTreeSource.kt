package com.kmj.vea.engine

/**
 * Selects the generic S5API frame-model object used by the always-initialized
 * descriptor child at +0x3E8.
 *
 * The high-level native initializer first selects a model context according
 * to its render mode. FUN_18004c950 then performs a direct child lookup on
 * that selected context, requires an object-valued property, and passes the
 * object to FUN_180060270. This is deliberately not a recursive lookup.
 */
object S5MegpoidFrameModelTreeSource {
    const val SELECTED_CONTEXT_OBJECT_KEY = "f614fc20c688ac0e946c958004874245"

    /**
     * Returns the exact object-valued child from an already selected model
     * context. The caller is responsible for reproducing the native
     * mode-dependent selection that yields the context passed to
     * FUN_18004c950; this method does not assume that the context is the
     * VTB2 root.
     *
     * The returned generic frame tree is not claimed to be the VTMG named
     * layer graph or a fully mapped inference graph.
     */
    fun extractFromSelectedModelContext(
        selectedModelContext: S5ModelObjectTree
    ): S5ModelObjectTree {
        val value = selectedModelContext.findByLookupKey(SELECTED_CONTEXT_OBJECT_KEY)
            ?: throw IllegalArgumentException(
                "Selected native model context is missing frame-model property '$SELECTED_CONTEXT_OBJECT_KEY'."
            )
        require(value is S5ModelValue.ObjectValue) {
            "Selected native frame-model property '$SELECTED_CONTEXT_OBJECT_KEY' must be an object."
        }
        return selectedModelContext.subtreeAtPath(SELECTED_CONTEXT_OBJECT_KEY)
            ?: throw IllegalStateException(
                "Native frame-model property '$SELECTED_CONTEXT_OBJECT_KEY' could not be wrapped as an object tree."
            )
    }

    /** Resolves the proven generic schema from an already selected model context. */
    fun buildIndexFromSelectedModelContext(
        selectedModelContext: S5ModelObjectTree
    ): S5ApiFrameModelTreeIndex =
        S5ApiFrameModelTreeIndex.from(
            extractFromSelectedModelContext(selectedModelContext)
        )
}
