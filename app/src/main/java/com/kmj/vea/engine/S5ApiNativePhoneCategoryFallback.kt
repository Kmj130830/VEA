package com.kmj.vea.engine

/**
 * Exact return values at FUN_180074a50's final short-label gate.
 *
 * Call only after the two direct alias tables, filtered-label lookup, active
 * context-tree lookup and global alias-to-canonical lookup have all missed.
 * This is deliberately separate from [S5ApiPhoneCategorySpecialCases], which
 * preserves the Android editor-facing category compatibility mapping.
 */
object S5ApiNativePhoneCategoryFallback {
    fun returnValueOrNullAfterLookupMiss(preparedLabel: String): Int? = when (preparedLabel) {
        "SIL", "Sil" -> 0
        "BR", "Br" -> 1
        else -> null
    }
}
