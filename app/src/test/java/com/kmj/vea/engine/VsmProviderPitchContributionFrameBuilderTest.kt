package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VsmProviderPitchContributionFrameBuilderTest {
    @Test
    fun expandsSelectorsIndependentlyThenCombinesThemAsAdditivePitchCents() {
        val tracks = VsmProviderPitchContributionFrameBuilder.build(
            selector2Curve = VsmProviderFrameParameterCurveSnapshot(
                defaultRawValue = 100,
                points = listOf(
                    VsmProviderFrameParameterPoint(tickOffset = 0, valueAfterTickOffset = 120),
                    VsmProviderFrameParameterPoint(tickOffset = 480, valueAfterTickOffset = 200)
                )
            ),
            selector4Curve = VsmProviderFrameParameterCurveSnapshot(
                defaultRawValue = 8191,
                points = listOf(
                    VsmProviderFrameParameterPoint(tickOffset = 0, valueAfterTickOffset = 4096),
                    VsmProviderFrameParameterPoint(tickOffset = 480, valueAfterTickOffset = -4096)
                )
            ),
            tempoMap = VsmTempoMap(),
            timeOriginTick = 0L,
            frameCount = 200
        )

        // Tick 0 maps to frame 86 with the 0.5 s render lead-in.
        assertEquals(100f, tracks.selector2BaseValueAt(0), 0f)
        assertEquals(1f, tracks.selector4NormalizedScaleAt(0), 0f)
        assertEquals(10_000f, tracks.pitchContributionCentsAt(0), 0f)

        assertEquals(120f, tracks.selector2BaseValueAt(86), 0f)
        assertEquals(4096f / 8191f, tracks.selector4NormalizedScaleAt(86), 0f)
        assertEquals(
            120f * (4096f / 8191f) * 100f,
            tracks.pitchContributionCentsAt(86),
            0.001f
        )

        // Tick 480 maps to frame 172; negative selector-4 values use 1/8192.
        assertEquals(200f, tracks.selector2BaseValueAt(172), 0f)
        assertEquals(-0.5f, tracks.selector4NormalizedScaleAt(172), 0.000001f)
        assertEquals(-10_000f, tracks.pitchContributionCentsAt(172), 0.001f)
    }

    @Test
    fun negativeBoundaryChangesTheValueBeforeTheFirstOutputFrame() {
        val tracks = VsmProviderPitchContributionFrameBuilder.build(
            selector2Curve = VsmProviderFrameParameterCurveSnapshot(
                defaultRawValue = 100,
                points = listOf(
                    VsmProviderFrameParameterPoint(tickOffset = -960, valueAfterTickOffset = 30)
                )
            ),
            selector4Curve = VsmProviderFrameParameterCurveSnapshot(
                defaultRawValue = 8191,
                points = emptyList()
            ),
            tempoMap = VsmTempoMap(),
            timeOriginTick = 0L,
            frameCount = 4
        )

        for (frame in 0 until tracks.frameCount) {
            assertEquals(30f, tracks.selector2BaseValueAt(frame), 0f)
            assertEquals(3_000f, tracks.pitchContributionCentsAt(frame), 0f)
        }
    }

    @Test
    fun selectorFourKeepsItsAsymmetricPositiveAndNegativeScalesWithoutClamping() {
        assertEquals(
            1f,
            VsmProviderPitchContributionFrameBuilder.normalizeSelector4(8191),
            0f
        )
        assertEquals(
            8192f / 8191f,
            VsmProviderPitchContributionFrameBuilder.normalizeSelector4(8192),
            0.000001f
        )
        assertEquals(
            -1f,
            VsmProviderPitchContributionFrameBuilder.normalizeSelector4(-8192),
            0.000001f
        )
        assertEquals(
            0f,
            VsmProviderPitchContributionFrameBuilder.normalizeSelector4(0),
            0f
        )
    }

    @Test
    fun curveAndOutputSnapshotsOwnTheirValues() {
        val mutablePoints = mutableListOf(
            VsmProviderFrameParameterPoint(tickOffset = 0, valueAfterTickOffset = 150)
        )
        val curve = VsmProviderFrameParameterCurveSnapshot(
            defaultRawValue = 100,
            points = mutablePoints
        )
        mutablePoints.clear()
        assertEquals(1, curve.pointCount)
        assertEquals(150, curve.copyPoints().single().valueAfterTickOffset)

        val tracks = VsmProviderPitchContributionFrameBuilder.build(
            selector2Curve = curve,
            selector4Curve = VsmProviderFrameParameterCurveSnapshot(
                defaultRawValue = 8191,
                points = emptyList()
            ),
            tempoMap = VsmTempoMap(),
            timeOriginTick = 0L,
            frameCount = 100
        )
        val copiedLane = tracks.copySelector2BaseValues()
        copiedLane.fill(-1f)

        assertEquals(150f, tracks.selector2BaseValueAt(86), 0f)
        assertEquals(15_000f, tracks.pitchContributionCentsAt(86), 0f)
    }


    @Test
    fun usesOneTempoMapOriginForProviderSelectorBoundaries() {
        val tracks = VsmProviderPitchContributionFrameBuilder.build(
            selector2Curve = VsmProviderFrameParameterCurveSnapshot(
                defaultRawValue = 10,
                points = listOf(
                    VsmProviderFrameParameterPoint(tickOffset = 0, valueAfterTickOffset = 20),
                    VsmProviderFrameParameterPoint(tickOffset = 480, valueAfterTickOffset = 30)
                )
            ),
            selector4Curve = VsmProviderFrameParameterCurveSnapshot(
                defaultRawValue = 8191,
                points = emptyList()
            ),
            tempoMap = VsmTempoMap(),
            timeOriginTick = 480L,
            frameCount = 180
        )

        // The native helper measures from the supplied 480-tick origin.
        // That origin itself maps to frame 86; the +480 tick boundary maps to 172.
        assertEquals(10f, tracks.selector2BaseValueAt(85), 0f)
        assertEquals(20f, tracks.selector2BaseValueAt(86), 0f)
        assertEquals(20f, tracks.selector2BaseValueAt(171), 0f)
        assertEquals(30f, tracks.selector2BaseValueAt(172), 0f)
        assertEquals(1_000f, tracks.pitchContributionCentsAt(85), 0f)
        assertEquals(2_000f, tracks.pitchContributionCentsAt(86), 0f)
        assertEquals(3_000f, tracks.pitchContributionCentsAt(172), 0f)
    }


    @Test
    fun integratesFromTheProviderOriginAcrossTempoChanges() {
        val tempo = VsmTempoMap(
            changes = listOf(VsmTempoChange(tick = 480, tempoHundredthsBpm = 6_000))
        )
        val tracks = VsmProviderPitchContributionFrameBuilder.build(
            selector2Curve = VsmProviderFrameParameterCurveSnapshot(
                defaultRawValue = 10,
                points = listOf(
                    VsmProviderFrameParameterPoint(tickOffset = 480, valueAfterTickOffset = 20)
                )
            ),
            selector4Curve = VsmProviderFrameParameterCurveSnapshot(
                defaultRawValue = 8191,
                points = emptyList()
            ),
            tempoMap = tempo,
            timeOriginTick = 480L,
            frameCount = 270
        )

        // 480 -> 960 is one second at 60 BPM, plus the 0.5 s lead-in.
        assertEquals(10f, tracks.selector2BaseValueAt(257), 0f)
        assertEquals(20f, tracks.selector2BaseValueAt(258), 0f)
        assertEquals(2_000f, tracks.pitchContributionCentsAt(258), 0f)
    }

    @Test
    fun rejectsEmptyOutputWindows() {
        assertThrows(IllegalArgumentException::class.java) {
            VsmProviderPitchContributionFrameBuilder.build(
                selector2Curve = VsmProviderFrameParameterCurveSnapshot(0, emptyList()),
                selector4Curve = VsmProviderFrameParameterCurveSnapshot(8191, emptyList()),
                tempoMap = VsmTempoMap(),
                timeOriginTick = 0L,
                frameCount = 0
            )
        }
    }
}
