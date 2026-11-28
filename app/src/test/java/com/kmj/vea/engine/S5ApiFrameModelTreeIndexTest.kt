package com.kmj.vea.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class S5ApiFrameModelTreeIndexTest {
    @Test
    fun resolvesInitialOperatorStageAndOptionalOperatorObjects() {
        val keys = S5ApiFrameModelPropertyKeys
        val tree = S5ModelObjectTree.parseUtf8(
            """{
                "${keys.INITIAL_OPERATOR_BANK}":{"weights":"*F32AAAA"},
                "${keys.OPTIONAL_PRE_STAGE_OPERATOR}":{"weights":"*F16BBBB"},
                "${keys.STAGE_OBJECT_ARRAY}":[
                    {
                        "${keys.STAGE_INNER_OPERATOR_BANK}":{"op0":{}},
                        "${keys.STAGE_SIDE_INPUTS":{"rows":[[1,2]]},
                        "${keys.STAGE_TERMINAL_OPERATOR}":{"projection":{}}
                    }
                ]
            }""".replace("${keys.STAGE_SIDE_INPUTS", "${keys.STAGE_SIDE_INPUTS}")
        )

        val index = S5ApiFrameModelTreeIndex.from(tree)

        assertEquals(1, index.stages.size)
        assertTrue(index.initialOperatorBankNode.fields.containsKey("weights"))
        assertTrue(index.optionalPreStageOperatorNode!!.fields.containsKey("weights"))
        assertEquals(0, index.stages.single().index)
        assertTrue(index.stages.single().innerOperatorBankNode().fields.containsKey("op0"))
        assertTrue(index.stages.single().sideInputNodeOrNull()!!.fields.containsKey("rows"))
        assertTrue(index.stages.single().terminalOperatorNode().fields.containsKey("projection"))
    }

    @Test
    fun acceptsMissingOrExplicitNullOptionalNodes() {
        val keys = S5ApiFrameModelPropertyKeys
        val initial = """{"${keys.INITIAL_OPERATOR_BANK}":{},"${keys.STAGE_OBJECT_ARRAY}":[]}"""
        assertNull(S5ApiFrameModelTreeIndex.from(S5ModelObjectTree.parseUtf8(initial))
            .optionalPreStageOperatorNode)

        val stage = """{"${keys.STAGE_INNER_OPERATOR_BANK}":{},"${keys.STAGE_SIDE_INPUTS":null,"${keys.STAGE_TERMINAL_OPERATOR}":{}}"""
            .replace("${keys.STAGE_SIDE_INPUTS", "${keys.STAGE_SIDE_INPUTS}")
        val withNull = """{"${keys.INITIAL_OPERATOR_BANK}":{},"${keys.STAGE_OBJECT_ARRAY}":[$stage]}"""
        assertNull(S5ApiFrameModelTreeIndex.from(S5ModelObjectTree.parseUtf8(withNull))
            .stages.single().sideInputNodeOrNull())
    }

    @Test
    fun rejectsMissingOrWronglyTypedRequiredNodes() {
        val keys = S5ApiFrameModelPropertyKeys
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelTreeIndex.from(
                S5ModelObjectTree.parseUtf8("""{"${keys.STAGE_OBJECT_ARRAY}":[]}""")
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            S5ApiFrameModelTreeIndex.from(
                S5ModelObjectTree.parseUtf8(
                    """{"${keys.INITIAL_OPERATOR_BANK}":{},"${keys.STAGE_OBJECT_ARRAY}":{}}"""
                )
            )
        }
        val badStage = """{"${keys.STAGE_INNER_OPERATOR_BANK}":{},"${keys.STAGE_TERMINAL_OPERATOR}":[]}"""
        val input = """{"${keys.INITIAL_OPERATOR_BANK}":{},"${keys.STAGE_OBJECT_ARRAY}":[$badStage]}"""
        val index = S5ApiFrameModelTreeIndex.from(S5ModelObjectTree.parseUtf8(input))
        assertThrows(IllegalArgumentException::class.java) {
            index.stages.single().terminalOperatorNode()
        }
        assertThrows(IllegalArgumentException::class.java) {
            index.stages.single().sideInputNodeOrNull()
        }
    }

    @Test
    fun preservesStageOrderAndAllowsAnEmptyStageList() {
        val keys = S5ApiFrameModelPropertyKeys
        val nodes = (0 until 3).joinToString(",") { """{"index":$it}""" }
        val json = """{"${keys.INITIAL_OPERATOR_BANK}":{},"${keys.STAGE_OBJECT_ARRAY}":[$nodes]}"""
        val index = S5ApiFrameModelTreeIndex.from(S5ModelObjectTree.parseUtf8(json))
        assertEquals(listOf(0, 1, 2), index.stages.map { it.index })

        val empty = """{"${keys.INITIAL_OPERATOR_BANK}":{},"${keys.STAGE_OBJECT_ARRAY}":[]}"""
        assertTrue(S5ApiFrameModelTreeIndex.from(S5ModelObjectTree.parseUtf8(empty)).stages.isEmpty())
    }
}
