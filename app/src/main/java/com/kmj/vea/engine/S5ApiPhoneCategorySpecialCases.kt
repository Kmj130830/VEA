package com.kmj.vea.engine

/**
 * Editor-facing category compatibility rules used by the aligned-phone
 * feature preparation path. This is not FUN_180074a50's final lookup-miss
 * fallback; that native behavior is kept separately in
 * [S5ApiNativePhoneCategoryFallback].
 */
object S5ApiPhoneCategorySpecialCases {
    fun fixedIndexOrNull(phoneLabel: String): Int? = when (phoneLabel) {
        "SIL", "Sil", "Br", "BR" -> 1
        else -> null
    }

    fun fixedIndexOrNull(event: VsmPhoneEvent): Int? =
        fixedIndexOrNull(event.canonicalPhoneLabel)
}
