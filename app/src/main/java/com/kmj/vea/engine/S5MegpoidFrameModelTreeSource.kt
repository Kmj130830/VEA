package com.kmj.vea.engine

/**
 * Selects the generic S5API frame-model object used by the always-initialized
 * descriptor child at +0x3E8.
 *
 * Func_47a12a73 first chooses a model context from the input root. For render
 * modes 2 and 3 it unwraps the child at MODEL_MODE_CONTEXT_KEY; for other
 * modes the root itself remains selected. FUN_18004c950 then performs a
 * direct child lookup on that selected context and requires an object value.
 */
object S5MegpoidFrameModelTreeSource {
    /** Child selected by FUN_180023760 when Func_47a12a73 sees mode 2 or 3. */
    const val MODEL_MODE_CONTEXT_KEY = "6dbe9f75292d82b3cc6c57bd65089b20"

    /** Object passed through FUN_18004c950 into FUN_180060270. */
    const val SELECTED_CONTEXT_OBJECT_KEY = "c688ac0ef614fc2004874245946c9580"

    /**
     * Mirrors Func_47a12a73's local_df0 selection for the +0x288 descriptor.
     * The render mode is an observed runtime value; this function does not
     * infer it from the voicebank ID or from tensor dimensions.
     */
    fun selectPrimaryDescriptorContext(
        modelTreeRoot: S5ModelObjectTree,
        renderMode: Int
    ): S5ModelObjectTree {
        if (renderMode != 2 && renderMode != 3) return modelTreeRoot

        return modelTreeRoot.subtreeAtPath(MODEL_MODE_CONTEXT_KEY)
            ?: throw IllegalArgumentException(
                "Render mode $renderMode requires model-context child '$MODEL_MODE_CONTEXT_KEY'."
            )
    }

    /**
     * Returns the exact object-valued child from an already selected model
     * context. This is a direct lookup, not a recursive search.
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

    /** Full model-root selection and frame-tree extraction for the primary descriptor. */
    fun extractForPrimaryDescriptor(
        modelTreeRoot: S5ModelObjectTree,
        renderMode: Int
    ): S5ModelObjectTree =
        extractFromSelectedModelContext(
            selectPrimaryDescriptorContext(modelTreeRoot, renderMode)
        )

    /** Resolves the generic frame-tree schema through the native primary-descriptor path. */
    fun buildIndexForPrimaryDescriptor(
        modelTreeRoot: S5ModelObjectTree,
        renderMode: Int
    ): S5ApiFrameModelTreeIndex =
        S5ApiFrameModelTreeIndex.from(
            extractForPrimaryDescriptor(modelTreeRoot, renderMode)
        )

    /** Resolves the schema when the caller already owns the selected context. */
    fun buildIndexFromSelectedModelContext(
        selectedModelContext: S5ModelObjectTree
    ): S5ApiFrameModelTreeIndex =
        S5ApiFrameModelTreeIndex.from(
            extractFromSelectedModelContext(selectedModelContext)
        )
}
