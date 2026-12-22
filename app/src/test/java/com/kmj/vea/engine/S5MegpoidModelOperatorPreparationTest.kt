package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidModelOperatorPreparationTest {
    @Test
    fun completeKnownOperatorDomainsReport100PercentWithoutClaimingGraphBinding() {
        val groups = S5MegpoidOperatorPreparationDomain.entries.map { domain ->
            S5MegpoidOperatorPreparationGroup(
                domain = domain,
                state = if (domain == S5MegpoidOperatorPreparationDomain.VTB2_CARRIER_FUSION) {
                    S5MegpoidOperatorPreparationState.NOT_ENABLED
                } else {
                    S5MegpoidOperatorPreparationState.PREPARED
                },
                itemCount = if (domain == S5MegpoidOperatorPreparationDomain.VTB2_CARRIER_FUSION) 0 else 1,
                detail = "test fixture"
            )
        }
        val report = S5MegpoidOperatorPreparationReport(
            groups = groups,
            unresolvedBindings = listOf("Independent graphs are not connected in this fixture.")
        )

        assertEquals(7, report.totalDomainCount)
        assertEquals(7, report.accountedDomainCount)
        assertEquals(100, report.operatorParameterPreparationPercent)
        assertTrue(report.allKnownOperatorParametersPrepared)
        assertFalse(report.fullForwardGraphBindingVerified)
    }

    @Test
    fun rejectsCoverageReportsThatOmitAnOperatorDomain() {
        val incomplete = S5MegpoidOperatorPreparationDomain.entries
            .dropLast(1)
            .map { domain ->
                S5MegpoidOperatorPreparationGroup(
                    domain = domain,
                    state = S5MegpoidOperatorPreparationState.PREPARED,
                    itemCount = 1,
                    detail = "test fixture"
                )
            }

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidOperatorPreparationReport(
                groups = incomplete,
                unresolvedBindings = emptyList()
            )
        }
    }

    @Test
    fun refusesToPrepareAlternateOperatorsWhenTheModelDoesNotSelectAlternateMode() {
        val modelPackage = S5VoicebankModelPackage(
            voicebankId = "test",
            componentId = "test",
            models = S5ModelArchive(emptyMap())
        )
        val runtime = PreparedMegpoidRuntime(
            modelPackage = modelPackage,
            namedLayerParameters = emptyList(),
            residualBlocks = emptyList(),
            runtimeOptions = S5MegpoidRuntimeOptionsDescriptor(
                param0 = 0,
                param1 = 1024,
                param2 = 513,
                param3 = 320,
                param4 = 32000,
                param5 = 1,
                param6 = 1,
                param13 = false,
                param14 = 0,
                param15 = 1,
                paramD00 = 1,
                paramD01 = false,
                paramD02 = 0.0,
                paramD03 = 0.0,
                paramD04 = false,
                paramD05 = 0.01,
                terminalSpectrumLogMagnitudePhase = false,
                carrierFusionEnabled = false,
                alternateTransitionEnabled = false,
                multipartThresholdModeEnabled = false,
                nearestPartMaskEnabled = false,
                partModulationIdentifier = null
            ),
            inputSchedules = emptyList()
        )

        try {
            assertThrows(IllegalStateException::class.java) {
                runtime.prepareAllKnownModelOperators(
                    options = S5MegpoidOperatorPreparationOptions(
                        nativeTerminalMode = 0,
                        frameHiddenActivation = S5ApiFrameHiddenActivation.TANH,
                        clampLeakyReluToFour = false,
                        finalTanhEnabled = true,
                        frameProjectionBranchIndex = 0
                    )
                )
            }
        } finally {
            runtime.close()
        }
    }
}
