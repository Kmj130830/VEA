package com.kmj.vea.engine

/**
 * Runtime-state inputs required to prepare the model's independent generic
 * S5API frame graph. These controls are deliberately explicit: they are
 * caller/render-state values, not values inferred from the VTB2 model mode.
 */
data class S5MegpoidOperatorPreparationOptions(
    val nativeTerminalMode: Int,
    val frameHiddenActivation: S5ApiFrameHiddenActivation,
    val clampLeakyReluToFour: Boolean,
    val finalTanhEnabled: Boolean,
    val frameProjectionBranchIndex: Int = 0
) {
    init {
        require(frameProjectionBranchIndex >= 0) {
            "Frame projection branch index must be non-negative."
        }
    }
}

/** One independently prepared operator-parameter domain. */
enum class S5MegpoidOperatorPreparationDomain {
    VTB2_SEQUENCE_TRANSITIONS,
    VTB2_RESIDUAL_BLOCKS,
    VTB2_MULTIPART_OUTPUT_HEAD,
    VTB2_CARRIER_FUSION,
    VTMG_NAMED_LAYER_PROJECTIONS,
    VTMG_NATIVE_DESCRIPTOR_TABLE,
    VTB2_GENERIC_FRAME_GRAPH
}

/**
 * PREPARED means the selected model tensors and operator-ready structures
 * have been decoded and validated. NOT_ENABLED means the model explicitly
 * does not select that optional operator family.
 */
enum class S5MegpoidOperatorPreparationState {
    PREPARED,
    NOT_ENABLED
}

data class S5MegpoidOperatorPreparationGroup(
    val domain: S5MegpoidOperatorPreparationDomain,
    val state: S5MegpoidOperatorPreparationState,
    val itemCount: Int,
    val detail: String
) {
    init {
        require(itemCount >= 0)
        require(detail.isNotBlank())
        require(state != S5MegpoidOperatorPreparationState.PREPARED || itemCount > 0) {
            "A prepared operator domain must report at least one prepared item."
        }
    }
}

/**
 * Coverage of all model-backed operator domains currently identified for
 * the supplied AI Megpoid V7 package. Optional domains disabled by the model
 * count as accounted for, not as missing work.
 *
 * This is parameter/operator preparation coverage, not a claim that the
 * separate VTB2, VTMG and generic frame graphs are one connected forward pass.
 */
data class S5MegpoidOperatorPreparationReport(
    val groups: List<S5MegpoidOperatorPreparationGroup>,
    val unresolvedBindings: List<String>
) {
    init {
        require(groups.map { it.domain }.toSet().size == groups.size) {
            "Each operator-preparation domain must appear exactly once."
        }
        require(groups.map { it.domain }.toSet() == S5MegpoidOperatorPreparationDomain.entries.toSet()) {
            "The report must account for every known model operator domain."
        }
        require(unresolvedBindings.all { it.isNotBlank() })
    }

    val totalDomainCount: Int
        get() = groups.size

    val accountedDomainCount: Int
        get() = groups.count {
            it.state == S5MegpoidOperatorPreparationState.PREPARED ||
                it.state == S5MegpoidOperatorPreparationState.NOT_ENABLED
        }

    /** All known, selected model operator parameter sets have been prepared. */
    val operatorParameterPreparationPercent: Int
        get() = if (totalDomainCount == 0) 0 else {
            accountedDomainCount * 100 / totalDomainCount
        }

    val allKnownOperatorParametersPrepared: Boolean
        get() = operatorParameterPreparationPercent == 100

    /**
     * Remains false until the distinct model graphs have a trace-verified
     * descriptor/input/output mapping and can be executed as one graph.
     */
    val fullForwardGraphBindingVerified: Boolean
        get() = false
}

/**
 * Prepared operator assets for all currently identified AI Megpoid V7 model
 * domains. The component graphs intentionally remain separate where their
 * native descriptor relationship has not been verified.
 *
 * The native VTMG descriptor handle is owned by [ownerRuntime]. Keep that
 * PreparedMegpoidRuntime alive while using this object; closing the runtime
 * releases the native descriptor arena.
 */
class S5MegpoidModelOperatorPreparation internal constructor(
    private val ownerRuntime: PreparedMegpoidRuntime,
    private val nativeParameterSet: S5MegpoidNativeParameterSet,
    val sequencePipeline: S5MegpoidAlternateSequenceTransitionPipeline,
    val activeMultipartOutputStage: S5MegpoidActiveMultipartProjectionStage,
    val carrierFusionActiveParameters: S5MegpoidCarrierFusionActiveParameters?,
    val sharedVtmgGraphPlan: S5VtmgMegpoidGraphPlan,
    val genericFrameSession: S5ApiFrameModelFrameSession,
    val report: S5MegpoidOperatorPreparationReport
) {
    /** Runtime-owned native table containing all nine VTMG weight/bias pairs. */
    val nativeNamedLayerParameterSet: S5MegpoidNativeParameterSet
        get() {
            ownerRuntime.requireOpenForOperatorBundle()
            return nativeParameterSet
        }

    /** Reset both independently stateful operator graphs at an utterance boundary. */
    fun resetHistories() {
        sequencePipeline.resetHistory()
        genericFrameSession.resetHistory()
    }
}
