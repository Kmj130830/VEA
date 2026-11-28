package com.kmj.vea.engine

/**
 * One tile extent passed by the native BlockMatrix +0x30 vtable wrapper.
 *
 * FUN_180072870 (32-bit storage) and FUN_1800723b0 (16-bit storage) process
 * complete 96-element extents in their main loop. Their tail paths dispatch
 * exact 32-, 64-, or 96-element extents through specialized child vtable
 * methods. This class records only the observed extent schedule; it does not
 * infer the child kernel's mathematical operation or buffer ABI.
 */
data class S5ApiBlockMatrixDispatchTile(
    val offset: Int,
    val extent: Int,
    val isTail: Boolean
) {
    init {
        require(offset >= 0)
        require(extent in setOf(
            S5ApiBlockMatrixNativeDispatch.FULL_TILE_EXTENT,
            S5ApiBlockMatrixNativeDispatch.TAIL_32_EXTENT,
            S5ApiBlockMatrixNativeDispatch.TAIL_64_EXTENT
        ))
    }
}

/**
 * Extent planner for the two recovered BlockMatrix +0x30 dispatch wrappers.
 *
 * The matrix's logical dispatch extent must be a multiple of 32 because the
 * recovered tail switch has only 32/64/96 cases. Main-loop tiles are 96.
 * The returned offsets describe the dispatched extent only; actual pointer
 * offsets for input, weights and output depend on the unresolved child vtable
 * contract and are intentionally not produced here.
 */
object S5ApiBlockMatrixNativeDispatch {
    const val VTABLE_DISPATCH_SLOT = 0x30
    const val FULL_TILE_EXTENT = 96
    const val TAIL_32_EXTENT = 32
    const val TAIL_64_EXTENT = 64

    fun plan(logicalExtent: Int): List<S5ApiBlockMatrixDispatchTile> {
        require(logicalExtent > 0) {
            "BlockMatrix dispatch extent must be positive."
        }
        require(logicalExtent % TAIL_32_EXTENT == 0) {
            "Native BlockMatrix dispatch extent must be a multiple of 32."
        }

        val fullTileCount = logicalExtent / FULL_TILE_EXTENT
        val remainder = logicalExtent % FULL_TILE_EXTENT
        val result = ArrayList<S5ApiBlockMatrixDispatchTile>(fullTileCount + 1)
        var offset = 0

        repeat(fullTileCount) {
            result += S5ApiBlockMatrixDispatchTile(
                offset = offset,
                extent = FULL_TILE_EXTENT,
                isTail = false
            )
            offset += FULL_TILE_EXTENT
        }

        if (remainder != 0) {
            require(remainder == TAIL_32_EXTENT || remainder == TAIL_64_EXTENT) {
                "Native BlockMatrix tail must be exactly 32 or 64 elements."
            }
            result += S5ApiBlockMatrixDispatchTile(
                offset = offset,
                extent = remainder,
                isTail = true
            )
        }

        check(result.sumOf { it.extent } == logicalExtent)
        check(result.zipWithNext().all { (left, right) ->
            left.offset + left.extent == right.offset
        })
        return result
    }
}
