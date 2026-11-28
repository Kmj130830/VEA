package com.kmj.vea.engine

/**
 * Ordered circular-history layout recovered from FUN_18005cba0.
 *
 * Ring 0 is the initial input history used by the first operator list.
 * Ring stageIndex + 1 is the nested stage's operator-history ring.
 *
 * All dimensions remain explicit native-state inputs. This class does not
 * invent the feature width returned by FUN_18004d660() or infer any model
 * tensor dimensions.
 */
class S5ApiFrameHistoryWorkspaceLayout private constructor(
    ringSpecs: List<S5ApiFrameHistoryRingSpec>,
    val initialOperatorCount: Int,
    val stageInnerOperatorCount: Int,
    stageDelaySteps: IntArray
) {
    val ringSpecs: List<S5ApiFrameHistoryRingSpec> = ringSpecs.toList()
    private val delaySteps = stageDelaySteps.copyOf()

    val stageCount: Int
        get() = delaySteps.size

    init {
        require(initialOperatorCount > 0) {
            "Native initial operator count must be positive."
        }
        require(stageInnerOperatorCount > 0) {
            "Native stage inner-operator count must be positive."
        }
        require(this.ringSpecs.size == stageCount + 1) {
            "Workspace must contain one initial ring and one ring per stage."
        }
        require(this.delaySteps.all { it >= 0 }) {
            "Native stage delay steps must be non-negative for a valid workspace."
        }
    }

    fun stageDelayStep(stageIndex: Int): Int {
        require(stageIndex in 0 until stageCount)
        return delaySteps[stageIndex]
    }

    /** Combined-workspace index read by the stage's inner operator list. */
    fun historyRingIndexForStage(stageIndex: Int): Int {
        require(stageIndex in 0 until stageCount)
        return stageIndex + 1
    }

    /**
     * Combined-workspace ring that receives the stage's activated first-C
     * values. The final stage has no following ring and returns null.
     */
    fun outputHistoryRingIndexAfterStage(stageIndex: Int): Int? {
        require(stageIndex in 0 until stageCount)
        return if (stageIndex + 1 < stageCount) stageIndex + 2 else null
    }

    /** FUN_180076080 appends its pre-stage residual output to stage ring zero. */
    fun appendInitialStageInput(
        workspace: S5ApiFrameHistoryWorkspace,
        frame: FloatArray
    ): Long {
        require(stageCount > 0) { "The native frame state has no nested stages." }
        require(workspace.ringCount == ringSpecs.size) {
            "Workspace ring count does not match the native frame-state layout."
        }
        return workspace.append(historyRingIndexForStage(0), frame)
    }

    fun copyStageDelaySteps(): IntArray = delaySteps.copyOf()

    fun createWorkspace(): S5ApiFrameHistoryWorkspace =
        S5ApiFrameHistoryWorkspace(ringSpecs)

    companion object {
        /**
         * Mirrors FUN_18005cba0:
         * - initial ring width is FUN_18004d660() and capacity is nextPow2(state[4]);
         * - each stage ring width is state[5] and capacity is
         *   nextPow2((state[6]-1)*stageDelayStep + 1).
         *
         * The caller supplies the three values recovered from the active
         * frame state because the native state object and its pointers do not
         * exist in the Android process.
         */
        fun fromNativeFrameState(
            initialInputFeatureCount: Int,
            initialOperatorCount: Int,
            stageChannels: Int,
            stageInnerOperatorCount: Int,
            stageDelaySteps: IntArray
        ): S5ApiFrameHistoryWorkspaceLayout {
            require(initialInputFeatureCount > 0)
            require(initialOperatorCount > 0)
            require(stageChannels > 0)
            require(stageInnerOperatorCount > 0)
            require(stageDelaySteps.all { it >= 0 })

            val specs = ArrayList<S5ApiFrameHistoryRingSpec>(stageDelaySteps.size + 1)
            specs += S5ApiFrameHistoryRingSpec(
                elementCount = initialInputFeatureCount,
                slotStride = alignUpToEight(initialInputFeatureCount),
                historySlots = nextPowerOfTwo(initialOperatorCount.toLong())
            )

            for (delayStep in stageDelaySteps) {
                val maximumAge = (stageInnerOperatorCount - 1L) * delayStep.toLong()
                val requiredSlots = maximumAge + 1L
                specs += S5ApiFrameHistoryRingSpec(
                    elementCount = stageChannels,
                    slotStride = alignUpToEight(stageChannels),
                    historySlots = nextPowerOfTwo(requiredSlots)
                )
            }

            return S5ApiFrameHistoryWorkspaceLayout(
                ringSpecs = specs,
                initialOperatorCount = initialOperatorCount,
                stageInnerOperatorCount = stageInnerOperatorCount,
                stageDelaySteps = stageDelaySteps
            )
        }

        private fun alignUpToEight(value: Int): Int {
            val aligned = (value.toLong() + 7L) and -8L
            require(aligned in 1..Int.MAX_VALUE.toLong())
            return aligned.toInt()
        }

        private fun nextPowerOfTwo(required: Long): Int {
            require(required in 1..(1L shl 30)) {
                "Native frame-history capacity exceeds the supported Kotlin array limit."
            }
            var capacity = 1L
            while (capacity < required) capacity = capacity shl 1
            return capacity.toInt()
        }
    }
}
