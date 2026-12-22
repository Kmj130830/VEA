package com.kmj.vea.engine

/**
 * Exact four-Boolean phase-track gate copied into the native render root by
 * FUN_1800ced10.
 *
 * The phase-track/history block runs when any of +0x1F70..+0x1F73 is true.
 * +0x1F71 additionally selects the newer theta-history lane and gates the
 * separate B310/B620 per-state transform. The loader rejects +0x1F72=true
 * unless +0x1F73 is also true.
 */
data class S5MegpoidNativePhaseTrackGate(
    val enabledAt1F70: Boolean,
    val phaseHistoryFlagAt1F71: Boolean,
    val enabledAt1F72: Boolean,
    val enabledAt1F73: Boolean
) {
    init {
        require(!enabledAt1F72 || enabledAt1F73) {
            "Native loader error E101B: +0x1F72 requires +0x1F73."
        }
    }

    /** Native combined gate around the raw phase and delayed theta/F0 ring. */
    val phaseTrackingEnabled: Boolean
        get() = enabledAt1F70 || phaseHistoryFlagAt1F71 ||
            enabledAt1F72 || enabledAt1F73

    /** +0x1F71 separately gates B310/B620 and one-frame-newer theta selection. */
    val perStateTransformEnabled: Boolean
        get() = phaseHistoryFlagAt1F71

    companion object {
        val DISABLED = S5MegpoidNativePhaseTrackGate(
            enabledAt1F70 = false,
            phaseHistoryFlagAt1F71 = false,
            enabledAt1F72 = false,
            enabledAt1F73 = false
        )
    }
}
