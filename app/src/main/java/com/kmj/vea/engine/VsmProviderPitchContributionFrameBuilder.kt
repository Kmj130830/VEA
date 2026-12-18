package com.kmj.vea.engine

/**
 * One indexed value returned by the VSM render-parameter provider.
 *
 * FUN_18007B7C0 reads the position through the item subobject's +0x10
 * accessor and the value for the following interval through its +0x20
 * accessor. The vendor-facing property name and units are intentionally
 * not assigned here.
 */
internal data class VsmProviderFrameParameterPoint(
    val tickOffset: Int,
    val valueAfterTickOffset: Int
)

/**
 * Owned snapshot of one selector's integer default and indexed values.
 * The original provider's array order is preserved because the native
 * frame expander consumes entries in that order.
 */
internal class VsmProviderFrameParameterCurveSnapshot(
    val defaultRawValue: Int,
    points: List<VsmProviderFrameParameterPoint>
) {
    private val ownedPoints = points.toList()

    val pointCount: Int
        get() = ownedPoints.size

    fun copyPoints(): List<VsmProviderFrameParameterPoint> = ownedPoints.toList()
}

/**
 * Independent frame tracks recovered from FUN_18007B7C0.
 *
 * Selector 2 is expanded as an integer-to-float lane. Selector 4 is
 * expanded separately and normalized with the native asymmetric scale.
 * The final cents contribution is selector2 * selector4 * 100.
 *
 * Arrays are owned copies. This class does not claim that either selector
 * is the editor's PitchPoint stream or a user-facing controller name.
 */
internal class VsmProviderPitchContributionFrameSnapshot(
    selector2BaseValues: FloatArray,
    selector4NormalizedScale: FloatArray,
    pitchContributionCents: FloatArray
) {
    private val baseValues = selector2BaseValues.copyOf()
    private val normalizedScale = selector4NormalizedScale.copyOf()
    private val pitchContribution = pitchContributionCents.copyOf()

    init {
        require(baseValues.isNotEmpty()) {
            "VSM provider pitch tracks must contain at least one frame."
        }
        require(normalizedScale.size == baseValues.size &&
            pitchContribution.size == baseValues.size) {
            "VSM provider pitch lanes must have identical frame counts."
        }
    }

    val frameCount: Int
        get() = baseValues.size

    fun selector2BaseValueAt(frameIndex: Int): Float {
        require(frameIndex in baseValues.indices)
        return baseValues[frameIndex]
    }

    fun selector4NormalizedScaleAt(frameIndex: Int): Float {
        require(frameIndex in normalizedScale.indices)
        return normalizedScale[frameIndex]
    }

    fun pitchContributionCentsAt(frameIndex: Int): Float {
        require(frameIndex in pitchContribution.indices)
        return pitchContribution[frameIndex]
    }

    fun copySelector2BaseValues(): FloatArray = baseValues.copyOf()

    fun copySelector4NormalizedScale(): FloatArray = normalizedScale.copyOf()

    fun copyPitchContributionCents(): FloatArray = pitchContribution.copyOf()
}

/**
 * Portable reconstruction of the distinct per-frame pitch contribution
 * produced by VSM's FUN_18007B7C0 for its selector-2 and selector-4 inputs.
 *
 * The frame coordinate is the same render timeline used by the Note-local
 * DirectPitches expander: tempo-map elapsed time from [frameOriginTick] to
 * frameOriginTick + [providerPositionTick] + each provider boundary tick,
 * a 0.5-second lead-in, 44.1 kHz sample rounding, then 256-sample frame
 * rounding. The selector lanes remain independent until their final
 * element-wise combination.
 */
internal object VsmProviderPitchContributionFrameBuilder {
    const val SELECTOR_2_BASE = 2
    const val SELECTOR_4_SCALE = 4

    private const val SELECTOR_4_POSITIVE_DIVISOR = 8191.0f
    private const val SELECTOR_4_NEGATIVE_MULTIPLIER = 0.00012207031f
    private const val CONTRIBUTION_SCALE = 100.0f

    fun build(
        selector2Curve: VsmProviderFrameParameterCurveSnapshot,
        selector4Curve: VsmProviderFrameParameterCurveSnapshot,
        tempoMap: VsmTempoMap,
        frameOriginTick: Long,
        providerPositionTick: Long,
        frameCount: Int
    ): VsmProviderPitchContributionFrameSnapshot {
        require(frameCount > 0) {
            "VSM provider pitch frame count must be positive."
        }

        val selector2 = expandCurve(
            curve = selector2Curve,
            tempoMap = tempoMap,
            frameOriginTick = frameOriginTick,
            providerPositionTick = providerPositionTick,
            frameCount = frameCount,
            convertValue = Int::toFloat
        )
        val selector4 = expandCurve(
            curve = selector4Curve,
            tempoMap = tempoMap,
            frameOriginTick = frameOriginTick,
            providerPositionTick = providerPositionTick,
            frameCount = frameCount,
            convertValue = ::normalizeSelector4
        )
        val contribution = FloatArray(frameCount) { frame ->
            selector2[frame] * selector4[frame] * CONTRIBUTION_SCALE
        }

        return VsmProviderPitchContributionFrameSnapshot(
            selector2BaseValues = selector2,
            selector4NormalizedScale = selector4,
            pitchContributionCents = contribution
        )
    }

    /**
     * Mirrors the native piecewise-constant loop. Each boundary fills frames
     * before its mapped frame with the current value, then changes the value
     * used by later frames. A boundary before frame zero changes the initial
     * output value; a boundary after the requested window leaves the
     * remaining window filled with the preceding value.
     *
     * Entries are deliberately not sorted here: the native provider's
     * enumeration order is consumed as supplied.
     */
    private fun expandCurve(
        curve: VsmProviderFrameParameterCurveSnapshot,
        tempoMap: VsmTempoMap,
        frameOriginTick: Long,
        providerPositionTick: Long,
        frameCount: Int,
        convertValue: (Int) -> Float
    ): FloatArray {
        val output = FloatArray(frameCount)
        var frameCursor = 0
        var currentValue = convertValue(curve.defaultRawValue)

        for (point in curve.copyPoints()) {
            if (frameCursor >= frameCount) break

            val boundaryFrame =
                VsmNoteDirectPitchFrameIndexBuilder.frameIndexForNoteTick(
                    tempoMap = tempoMap,
                    frameOriginTick = frameOriginTick,
                    notePositionTick = providerPositionTick,
                    directPitchTickOffset = point.tickOffset
                )
            val boundedEnd = minOf(boundaryFrame, frameCount.toLong())
            if (boundedEnd > frameCursor.toLong()) {
                val endIndex = boundedEnd.toInt()
                output.fill(currentValue, frameCursor, endIndex)
                frameCursor = endIndex
            }

            currentValue = convertValue(point.valueAfterTickOffset)
        }

        if (frameCursor < frameCount) {
            output.fill(currentValue, frameCursor, frameCount)
        }
        return output
    }

    /** Exact signed conversion recovered for selector 4 in FUN_18007B7C0. */
    internal fun normalizeSelector4(rawValue: Int): Float {
        val value = rawValue.toFloat()
        return if (value >= 0.0f) {
            value / SELECTOR_4_POSITIVE_DIVISOR
        } else {
            value * SELECTOR_4_NEGATIVE_MULTIPLIER
        }
    }
}
