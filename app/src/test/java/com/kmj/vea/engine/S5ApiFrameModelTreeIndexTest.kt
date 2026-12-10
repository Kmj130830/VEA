package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiFrameModelTreeIndexTest {
    private val keys = S5ApiFrameModelPropertyKeys

    private fun root(
        stages: String = "[]",
        outputWidth: String = "32",
        initialOperator: String = "{}",
        optionalPreStage: String? = null,
        auxiliaryColumns: String = "0",
        auxiliaryRows: String = "0",
        auxiliaryHistory: String? = null
    ): String {
        val optional = optionalPreStage?.let {
            ",\"${keys.OPTIONAL_PRE_STAGE_OPERATOR}\":$it"
        } ?: ""
        val auxiliary = auxiliaryHistory?.let {
            ",\"${keys.AUXILIARY_HISTORY_MATRIX}\":$it"
        } ?: ""
        val configuration = """{
            "${keys.PRE_STAGE_ENABLED}":${optionalPreStage != null},
            "${keys.PRE_STAGE_BASE_INPUT_WIDTH}":$auxiliaryColumns,
            "${keys.AUXILIARY_HISTORY_MATRIX_ROW_COUNT}":$auxiliaryRows,
            "${keys.FINAL_OUTPUT_VECTOR_WIDTH}":$outputWidth
        }""".trimIndent()
        return """{"${keys.FRAME_CONFIGURATION}":$configuration,"${keys.INITIAL_OPERATOR_BANK}":$initialOperator,"${keys.STAGE_OBJECT_ARRAY}":$stages$optional$auxiliary}"""
    }

    @Test
    fun parsesTheObservedMegpoidFrameTreeShape() {
        val stages = (0 until 9).joinToString(",") {
            """{
                "${keys.STAGE_INNER_OPERATOR_BANK}":{},
                "${keys.STAGE_TERMINAL_OPERATOR}":{}
            }""".trimIndent()
        }
        val index = S5ApiFrameModelTreeIndex.from(
            S5ModelObjectTree.parseUtf8(
                root(
                    stages = "[$stages]",
                    outputWidth = "128",
                    initialOperator = """{"weight":{},"bias":{}}"""
                )
            )
        )

        assertEquals(9, index.stages.size)
        assertEquals(128, index.finalOutputVectorWidth)
        assertEquals(false, index.preStageEnabled)
        assertNull(index.optionalPreStageOperatorNode)
        assertEquals(0, index.auxiliaryHistoryMatrixColumnCount)
        assertEquals(0, index.auxiliaryHistoryMatrixRowCount)
        assertTrue(index.stages.all { it.sideInputNodeOrNull() == null })
    }

    @Test
    fun rejectsMissingOrWronglyTypedFrameConfigurationObject() {
        val missing = """{"${keys.INITIAL_OPERATOR_BANK}":{},"${keys.STAGE_OBJECT_ARRAY}":[]}"""
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelTreeIndex.from(S5ModelObjectTree.parseUtf8(missing))
        }

        val wrongType = """{
            "${keys.FRAME_CONFIGURATION}":[],
            "${keys.INITIAL_OPERATOR_BANK}":{},
            "${keys.STAGE_OBJECT_ARRAY}":[]
        }""".trimIndent()
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelTreeIndex.from(S5ModelObjectTree.parseUtf8(wrongType))
        }
    }

    @Test
    fun resolvesInitialOperatorStageAndOptionalOperatorObjects() {
        val stage = """{
            "${keys.STAGE_INNER_OPERATOR_BANK}":{"op0":{}},
            "${keys.STAGE_SIDE_INPUTS}":{"rows":[[1,2]]},
            "${keys.STAGE_TERMINAL_OPERATOR}":{"projection":{}}
        }"""
        val index = S5ApiFrameModelTreeIndex.from(
            S5ModelObjectTree.parseUtf8(root(
                stages = "[$stage]",
                outputWidth = "32",
                initialOperator = """{"weights":"*F32AAAA"}""",
                optionalPreStage = """{"weights":"*F16BBBB"}"""
            ))
        )

        assertEquals(1, index.stages.size)
        assertEquals(32, index.finalOutputVectorWidth)
        assertTrue(index.initialOperatorBankNode.fields.containsKey("weights"))
        assertTrue(index.optionalPreStageOperatorNode!!.fields.containsKey("weights"))
        assertEquals(0, index.stages.single().index)
        assertTrue(index.stages.single().innerOperatorBankNode().fields.containsKey("op0"))
        assertTrue(index.stages.single().sideInputNodeOrNull()!!.fields.containsKey("rows"))
        assertTrue(index.stages.single().terminalOperatorNode().fields.containsKey("projection"))
    }

    @Test
    fun acceptsMissingOrExplicitNullOptionalNodes() {
        val stage = """{
            "${keys.STAGE_INNER_OPERATOR_BANK}":{},
            "${keys.STAGE_SIDE_INPUTS}":null,
            "${keys.STAGE_TERMINAL_OPERATOR}":{}
        }"""
        val withNull = S5ApiFrameModelTreeIndex.from(
            S5ModelObjectTree.parseUtf8(root(stages = "[$stage]"))
        )
        assertNull(withNull.optionalPreStageOperatorNode)
        assertNull(withNull.stages.single().sideInputNodeOrNull())

        val withOptional = S5ApiFrameModelTreeIndex.from(
            S5ModelObjectTree.parseUtf8(root(optionalPreStage = "{}"))
        )
        assertTrue(withOptional.optionalPreStageOperatorNode != null)
    }

    @Test
    fun rejectsMissingOrWronglyTypedRequiredNodes() {
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelTreeIndex.from(
                S5ModelObjectTree.parseUtf8(
                    """{"${keys.FINAL_OUTPUT_VECTOR_WIDTH}":32,"${keys.STAGE_OBJECT_ARRAY}":[]}"""
                )
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelTreeIndex.from(
                S5ModelObjectTree.parseUtf8(root(stages = "{}"))
            )
        }

        val badStage = """{
            "${keys.STAGE_INNER_OPERATOR_BANK}":{},
            "${keys.STAGE_SIDE_INPUTS}":[],
            "${keys.STAGE_TERMINAL_OPERATOR}":[]
        }"""
        val index = S5ApiFrameModelTreeIndex.from(
            S5ModelObjectTree.parseUtf8(root(stages = "[$badStage]"))
        )
        assertThrows(IllegalArgumentException::class.java) {
            index.stages.single().terminalOperatorNode()
        }
        assertThrows(IllegalArgumentException::class.java) {
            index.stages.single().sideInputNodeOrNull()
        }
    }

    @Test
    fun preservesStageOrderAndAllowsAnEmptyStageList() {
        val nodes = (0 until 3).joinToString(",") { """{"index":$it}""" }
        val index = S5ApiFrameModelTreeIndex.from(
            S5ModelObjectTree.parseUtf8(root(stages = "[$nodes]"))
        )
        assertEquals(listOf(0, 1, 2), index.stages.map { it.index })

        val empty = S5ApiFrameModelTreeIndex.from(
            S5ModelObjectTree.parseUtf8(root(stages = "[]"))
        )
        assertTrue(empty.stages.isEmpty())
    }

    @Test
    fun readsFinalOutputVectorWidthUsingTheNativeNumericReader() {
        val scalar = S5ApiFrameModelTreeIndex.from(
            S5ModelObjectTree.parseUtf8(root(outputWidth = "64.9"))
        )
        assertEquals(64, scalar.finalOutputVectorWidth)

        val firstArrayValue = S5ApiFrameModelTreeIndex.from(
            S5ModelObjectTree.parseUtf8(root(outputWidth = "[48.8,96.0]"))
        )
        assertEquals(48, firstArrayValue.finalOutputVectorWidth)
    }

    @Test
    fun rejectsMissingEmptyNonNumericAndNonPositiveFinalOutputWidths() {
        val missing = """{"${keys.INITIAL_OPERATOR_BANK}":{},"${keys.STAGE_OBJECT_ARRAY}":[]}"""
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelTreeIndex.from(S5ModelObjectTree.parseUtf8(missing))
        }
        for (value in listOf("[]", "\"bad\"", "0", "-1", "1e100")) {
            assertThrows(IllegalArgumentException::class.java) {
                S5ApiFrameModelTreeIndex.from(
                    S5ModelObjectTree.parseUtf8(root(outputWidth = value))
                )
            }
        }
    }

    @Test
    fun indexesNativePreStageEnableAndBothAuxiliaryHistoryDimensions() {
        val index = S5ApiFrameModelTreeIndex.from(
            S5ModelObjectTree.parseUtf8(
                root(
                    optionalPreStage = "{}",
                    auxiliaryColumns = "7.9",
                    auxiliaryRows = "[5.8,10.0]",
                    auxiliaryHistory = "[]"
                )
            )
        )

        assertTrue(index.preStageEnabled)
        assertTrue(index.optionalPreStageOperatorNode != null)
        assertEquals(7, index.auxiliaryHistoryMatrixColumnCount)
        assertEquals(5, index.auxiliaryHistoryMatrixRowCount)

        val disabled = S5ApiFrameModelTreeIndex.from(
            S5ModelObjectTree.parseUtf8(root())
        )
        assertEquals(false, disabled.preStageEnabled)
        assertEquals(0, disabled.auxiliaryHistoryMatrixColumnCount)
        assertEquals(0, disabled.auxiliaryHistoryMatrixRowCount)
    }

    @Test
    fun rejectsEnabledPreStageWithoutItsNativeOperatorObject() {
        val enabledWithoutObject = root().replace("false", "true")
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelTreeIndex.from(
                S5ModelObjectTree.parseUtf8(enabledWithoutObject)
            )
        }
    }

}
