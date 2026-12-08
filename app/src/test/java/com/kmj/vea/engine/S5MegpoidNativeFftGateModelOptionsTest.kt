package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftGateModelOptionsTest {
    @Test
    fun missingValuesUseNativeRenderRootDefaults() {
        val parsed = S5MegpoidNativeFftGateModelOptions.fromSelectedRenderConfig(
            S5ModelObjectTree.parseUtf8("""{}""")
        )

        assertEquals(0, parsed.renderMode3400)
        assertFalse(parsed.flag8B9)
        assertFalse(parsed.flag8BB)
        assertFalse(parsed.modelFieldsAllowFftSkip)
    }

    @Test
    fun readsThreeExactModelGateValuesFromRuntimeOptionsTree() {
        val tree = S5ModelObjectTree.parseUtf8(
            """{
              "f4e011d914c8e2b43b6001d3b1b25d61": 2,
              "cbd2fdc974d29ff082731867aaf987ef": false,
              "c66fd316423b92858a57f3d97e637544": false
            }"""
        )

        val parsed = S5MegpoidNativeFftGateModelOptions.fromSelectedRenderConfig(tree)

        assertEquals(2, parsed.renderMode3400)
        assertFalse(parsed.flag8B9)
        assertFalse(parsed.flag8BB)
        assertTrue(parsed.modelFieldsAllowFftSkip)
    }

    @Test
    fun eitherTrueBooleanBlocksModelOnlyFftSkipPredicate() {
        val firstFlag = S5ModelObjectTree.parseUtf8(
            """{
              "f4e011d914c8e2b43b6001d3b1b25d61": 3,
              "cbd2fdc974d29ff082731867aaf987ef": true
            }"""
        )
        val secondFlag = S5ModelObjectTree.parseUtf8(
            """{
              "f4e011d914c8e2b43b6001d3b1b25d61": 3,
              "c66fd316423b92858a57f3d97e637544": true
            }"""
        )

        assertFalse(
            S5MegpoidNativeFftGateModelOptions.fromSelectedRenderConfig(firstFlag)
                .modelFieldsAllowFftSkip
        )
        assertFalse(
            S5MegpoidNativeFftGateModelOptions.fromSelectedRenderConfig(secondFlag)
                .modelFieldsAllowFftSkip
        )
    }

    @Test
    fun renderModeBelowTwoDoesNotSatisfyModelOnlyFftSkipPredicate() {
        val tree = S5ModelObjectTree.parseUtf8(
            """{
              "f4e011d914c8e2b43b6001d3b1b25d61": 1,
              "cbd2fdc974d29ff082731867aaf987ef": false,
              "c66fd316423b92858a57f3d97e637544": false
            }"""
        )

        val parsed = S5MegpoidNativeFftGateModelOptions.fromSelectedRenderConfig(tree)
        assertFalse(parsed.modelFieldsAllowFftSkip)
    }

    @Test
    fun rejectsWrongTypesAndNonIntegralRenderMode() {
        val wrongModeType = S5ModelObjectTree.parseUtf8(
            """{"f4e011d914c8e2b43b6001d3b1b25d61": true}"""
        )
        val fractionalMode = S5ModelObjectTree.parseUtf8(
            """{"f4e011d914c8e2b43b6001d3b1b25d61": 2.5}"""
        )
        val wrongFlagType = S5ModelObjectTree.parseUtf8(
            """{"cbd2fdc974d29ff082731867aaf987ef": 0}"""
        )

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftGateModelOptions.fromSelectedRenderConfig(wrongModeType)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftGateModelOptions.fromSelectedRenderConfig(fractionalMode)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftGateModelOptions.fromSelectedRenderConfig(wrongFlagType)
        }
    }
}
