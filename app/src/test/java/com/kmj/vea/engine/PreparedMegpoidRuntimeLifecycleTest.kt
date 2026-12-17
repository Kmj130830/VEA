package com.kmj.vea.engine

import org.junit.Assert.assertThrows
import org.junit.Test

class PreparedMegpoidRuntimeLifecycleTest {
    @Test
    fun closeIsIdempotentAndPreventsLazyNativeParameterSetCreation() {
        val modelPackage = S5VoicebankModelPackage(
            voicebankId = "test",
            componentId = "test",
            models = S5ModelArchive(emptyMap())
        )
        val options = S5MegpoidRuntimeOptionsDescriptor(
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
        )
        val runtime = PreparedMegpoidRuntime(
            modelPackage = modelPackage,
            namedLayerParameters = emptyList(),
            residualBlocks = emptyList(),
            runtimeOptions = options,
            inputSchedules = emptyList()
        )

        runtime.close()
        runtime.close()

        assertThrows(IllegalStateException::class.java) {
            runtime.nativeNamedLayerParameterSet
        }
    }
}
