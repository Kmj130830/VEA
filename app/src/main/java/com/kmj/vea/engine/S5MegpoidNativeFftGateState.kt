package com.kmj.vea.engine

/**
 * Complete native excitation-FFT gate state from FUN_1800C7AD0.
 *
 * The three model options are read from the selected VTB2 runtime-options
 * node. The remaining fields describe mutable render-root state:
 * +0x8B0 FILE output, +0x36C9 golden dump, and +0x36C8/+0x3700/+0x3708
 * golden injection state.
 */
internal data class S5MegpoidNativeFftGateState(
    val modelOptions: S5MegpoidNativeFftGateModelOptions,
    val hasRootFileOutputHandle: Boolean = false,
    val goldenDumpEnabled: Boolean = false,
    val goldenInjectionEnabled: Boolean = false,
    val goldenInjectionRangeEmpty: Boolean = true
) {
    /**
     * Full native predicate:
     * mode>=2 && !flag8B9 && !flag8BB && root[+0x8B0]==null
     * && !root[+0x36C9]
     * && (!root[+0x36C8] || root[+0x3700]==root[+0x3708]).
     */
    val skipsExcitationFft: Boolean
        get() = modelOptions.modelFieldsAllowFftSkip &&
            !hasRootFileOutputHandle &&
            !goldenDumpEnabled &&
            (!goldenInjectionEnabled || goldenInjectionRangeEmpty)

    companion object {
        /**
         * State for the normal AI Megpoid V7 setup path:
         * no +0x638 output path, no MRW_GOLDEN_DUMP, and no
         * MRW_GOLDEN_INJECT environment override.
         */
        fun normalMegpoidDefault(
            modelOptions: S5MegpoidNativeFftGateModelOptions
        ): S5MegpoidNativeFftGateState = S5MegpoidNativeFftGateState(
            modelOptions = modelOptions
        )
    }
}
