package com.kmj.vea.engine

/**
 * Selects the generic S5API frame-model object used by the always-initialized
 * descriptor child at +0x3E8.
 *
 * Native FUN_18004c950 performs a direct child lookup on the supplied model
 * object, requires an object-valued property, and passes that object to
 * FUN_180060270. This is deliberately not a recursive lookup: selecting a
 * nested object with the same key would not reproduce the native contract.
 */
object S5MegpoidFrameModelTreeSource {
    const val ROOT_OBJECT_KEY = "f614fc20c688ac0e946c958004874245"

    /**
     * Returns the exact object-valued child from the VTB2 root.
     *
     * The result is a generic S5API frame-model tree. Its presence and schema
     * do not by themselves establish that its tensors are the shared VTMG
     * named-layer weights or that it is ready for inference.
     */
    fun extractFromVtb2Root(root: S5ModelObjectTree): S5ModelObjectTree {
        val value = root.findByLookupKey(ROOT_OBJECT_KEY)
            ?: throw IllegalArgumentException(
                "AI Megpoid VTB2 root is missing native frame-model property '$ROOT_OBJECT_KEY'."
            )
        require(value is S5ModelValue.ObjectValue) {
            "AI Megpoid VTB2 frame-model property '$ROOT_OBJECT_KEY' must be an object."
        }
        return root.subtreeAtPath(ROOT_OBJECT_KEY)
            ?: throw IllegalStateException(
                "Native frame-model property '$ROOT_OBJECT_KEY' could not be wrapped as an object tree."
            )
    }

    /** Extracts the native frame-model object and resolves its proven root schema. */
    fun buildIndexFromVtb2Root(root: S5ModelObjectTree): S5ApiFrameModelTreeIndex =
        S5ApiFrameModelTreeIndex.from(extractFromVtb2Root(root))
}
