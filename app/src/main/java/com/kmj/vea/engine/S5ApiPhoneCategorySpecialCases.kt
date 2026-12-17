package com.kmj.vea.engine

/** Exact short-label return cases recovered from FUN_180074a50. */
object S5ApiPhoneCategorySpecialCases {
    // The native fallback value is zero for SIL/Sil; only BR/Br set the value to one.
    fun fixedIndexOrNull(phoneLabel: String): Int? = when (phoneLabel) {
        "SIL", "Sil" -> 0
        "Br", "BR" -> 1
        else -> null
    }

    fun fixedIndexOrNull(event: VsmPhoneEvent): Int? =
        fixedIndexOrNull(event.canonicalPhoneLabel)
}
