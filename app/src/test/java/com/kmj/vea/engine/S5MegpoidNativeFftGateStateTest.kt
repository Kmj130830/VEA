package com.kmj.vea.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class S5MegpoidNativeFftGateStateTest {
    private val skipEligibleModel = S5MegpoidNativeFftGateModelOptions(
        renderMode3400 = 4,
        flag8B9 = false,
        flag8BB = false
    )

    @Test
    fun normalMegpoidDefaultSatisfiesFullNativeSkipPredicate() {
        val state = S5MegpoidNativeFftGateState.normalMegpoidDefault(skipEligibleModel)
        assertTrue(state.skipsExcitationFft)
    }

    @Test
    fun activeRootFileOutputPreventsFftSkip() {
        val state = S5MegpoidNativeFftGateState(
            modelOptions = skipEligibleModel,
            hasRootFileOutputHandle = true
        )
        assertFalse(state.skipsExcitationFft)
    }

    @Test
    fun goldenDumpPreventsFftSkip() {
        val state = S5MegpoidNativeFftGateState(
            modelOptions = skipEligibleModel,
            goldenDumpEnabled = true
        )
        assertFalse(state.skipsExcitationFft)
    }

    @Test
    fun nonEmptyGoldenInjectionRangePreventsFftSkip() {
        val state = S5MegpoidNativeFftGateState(
            modelOptions = skipEligibleModel,
            goldenInjectionEnabled = true,
            goldenInjectionRangeEmpty = false
        )
        assertFalse(state.skipsExcitationFft)
    }

    @Test
    fun emptyGoldenInjectionRangeStillAllowsSkip() {
        val state = S5MegpoidNativeFftGateState(
            modelOptions = skipEligibleModel,
            goldenInjectionEnabled = true,
            goldenInjectionRangeEmpty = true
        )
        assertTrue(state.skipsExcitationFft)
    }

    @Test
    fun modelOptionsMustAlsoSatisfyThePredicate() {
        val state = S5MegpoidNativeFftGateState(
            modelOptions = S5MegpoidNativeFftGateModelOptions(
                renderMode3400 = 1,
                flag8B9 = false,
                flag8BB = false
            )
        )
        assertFalse(state.skipsExcitationFft)
    }
}
