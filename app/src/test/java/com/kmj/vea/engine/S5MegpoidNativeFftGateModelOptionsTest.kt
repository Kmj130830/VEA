package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class S5MegpoidNativeFftGateModelOptionsTest {
    @Test
    fun missingValuesUseNativeRenderRootDefaults() {
        val parsed = S5MegpoidNativeFftGateModelOptions.fromRuntimeOptionsTree(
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

        val parsed = S5MegpoidNativeFftGateModelOptions.fromRuntimeOptionsTree(tree)

        assertEquals(2, parsed.renderMode3400)
        assertFalse(parsed.flag8B9)
        assertFalse(parsed.flag8BB)
        assertTrue(parsed.modelFieldsAllowFftSkip)
    }

    @Test
    fun suppliedAiMegpoidV7OptionsSatisfyModelOnlySkipPredicate() {
        // Values read from the selected runtime-options object in AI_Megpoid.vtb2.
        val tree = S5ModelObjectTree.parseUtf8(
            """{
              "f4e011d914c8e2b43b6001d3b1b25d61": 4,
              "cbd2fdc974d29ff082731867aaf987ef": false,
              "c66fd316423b92858a57f3d97e637544": false
            }"""
        )

        val parsed = S5MegpoidNativeFftGateModelOptions.fromRuntimeOptionsTree(tree)

        assertEquals(4, parsed.renderMode3400)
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
            S5MegpoidNativeFftGateModelOptions.fromRuntimeOptionsTree(firstFlag)
                .modelFieldsAllowFftSkip
        )
        assertFalse(
            S5MegpoidNativeFftGateModelOptions.fromRuntimeOptionsTree(secondFlag)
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

        val parsed = S5MegpoidNativeFftGateModelOptions.fromRuntimeOptionsTree(tree)
        assertFalse(parsed.modelFieldsAllowFftSkip)
    }

    @Test
    fun nativeIntegerReaderCoercesBooleanAndFractionalNumber() {
        val trueMode = S5MegpoidNativeFftGateModelOptions.fromRuntimeOptionsTree(
            S5ModelObjectTree.parseUtf8(
                """{"f4e011d914c8e2b43b6001d3b1b25d61": true}"""
            )
        )
        val fractionalMode = S5MegpoidNativeFftGateModelOptions.fromRuntimeOptionsTree(
            S5ModelObjectTree.parseUtf8(
                """{"f4e011d914c8e2b43b6001d3b1b25d61": 2.5}"""
            )
        )

        assertEquals(1, trueMode.renderMode3400)
        assertEquals(2, fractionalMode.renderMode3400)
    }

    @Test
    fun rejectsNonNumericModeAndNonBooleanGateFlags() {
        val wrongModeType = S5ModelObjectTree.parseUtf8(
            """{"f4e011d914c8e2b43b6001d3b1b25d61": "4"}"""
        )
        val wrongFlagType = S5ModelObjectTree.parseUtf8(
            """{"cbd2fdc974d29ff082731867aaf987ef": 0}"""
        )

        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftGateModelOptions.fromRuntimeOptionsTree(wrongModeType)
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5MegpoidNativeFftGateModelOptions.fromRuntimeOptionsTree(wrongFlagType)
        }
    }
}
