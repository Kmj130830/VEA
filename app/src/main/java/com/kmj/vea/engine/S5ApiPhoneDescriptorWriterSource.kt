package com.kmj.vea.engine

/**
 * Value snapshot of the source fields consumed by Func_5fd62874 immediately
 * before it calls FUN_180056d60 to populate its own context +0xD0 descriptor.
 *
 * This is deliberately a separate input type from S5ApiDefaultPhoneFeatureDescriptor:
 * the source offsets belong to the Func_5fd62874 owner object, not to the
 * descriptor itself and not to Func_417eec3e's independently supplied context.
 *
 * FUN_180047cb0(categoryMap) returns the greatest category index stored in
 * the native phone-category tree; Func_5fd62874 adds one before writing
 * descriptor +0x10. No phone category IDs are synthesized here.
 */
data class S5ApiPhoneDescriptorWriterSource(
    val maximumPhoneCategoryIndex: Int,
    val minimumPhoneSecondsAt48: Float,
    val maximumPhoneSecondsAt4C: Float,
    val followingContextCountAtA0: Int,
    val precedingContextCountAt9C: Int,
    val includeLeadingFlagPairRawAtA8: Int,
    val layoutModeRawAtA9: Int,
    val auxiliaryByteRawAtAA: Int,
    val opaqueDwordAtA4: Int,
    val opaqueDwordAtAC: Int,
    val framePeriodNumeratorIntAt50: Int,
    val framePeriodDenominatorFloatAt54: Float,
    val contextFlagRawAtCE0: Int,
    val contextFlagRawAtCE1: Int
) {
    init {
        require(maximumPhoneCategoryIndex >= S5ApiPhoneCategoryMap.CATEGORY_COUNT - 1) {
            "The native category tree's maximum index cannot fit all recovered phone categories."
        }
        require(minimumPhoneSecondsAt48.isFinite() && minimumPhoneSecondsAt48 > 0f) {
            "The +0x48 phone-duration lower bound must be finite and positive."
        }
        require(maximumPhoneSecondsAt4C.isFinite() &&
            maximumPhoneSecondsAt4C > minimumPhoneSecondsAt48) {
            "The +0x4C phone-duration upper bound must exceed the lower bound."
        }
        require(followingContextCountAtA0 >= 0 && precedingContextCountAt9C >= 0) {
            "Native phone context counts cannot be negative."
        }
        requireByte(includeLeadingFlagPairRawAtA8, "source +0xA8")
        requireByte(layoutModeRawAtA9, "source +0xA9")
        requireByte(auxiliaryByteRawAtAA, "source +0xAA")
        requireByte(contextFlagRawAtCE0, "source +0xCE0")
        requireByte(contextFlagRawAtCE1, "source +0xCE1")
        require(framePeriodDenominatorFloatAt54.isFinite() &&
            framePeriodDenominatorFloatAt54 > 0f) {
            "The +0x54 frame-period denominator must be finite and positive."
        }
        require(framePeriodNumeratorIntAt50 > 0) {
            "The +0x50 frame-period numerator must be positive."
        }
        val framePeriod = framePeriodNumeratorIntAt50.toFloat() /
            framePeriodDenominatorFloatAt54
        require(framePeriod.isFinite() && framePeriod > 0f) {
            "The native float32 frame-period calculation is not finite and positive."
        }
    }

    /**
     * Reconstructs only the fields written by FUN_180056d60 into the
     * +0xD0 phone descriptor. The +0x50 integer is narrowed to float32
     * before division, matching CVTDQ2PS followed by DIVSS in native code.
     */
    fun toDescriptor(): S5ApiDefaultPhoneFeatureDescriptor {
        val categoryWidth = Math.addExact(maximumPhoneCategoryIndex, 1)
        val framePeriodSeconds = framePeriodNumeratorIntAt50.toFloat() /
            framePeriodDenominatorFloatAt54
        return S5ApiDefaultPhoneFeatureDescriptor(
            categoryWidthAt10 = categoryWidth,
            minimumPhoneSecondsAt14 = minimumPhoneSecondsAt48,
            maximumPhoneSecondsAt18 = maximumPhoneSecondsAt4C,
            followingContextCountAt1C = followingContextCountAtA0,
            precedingContextCountAt20 = precedingContextCountAt9C,
            includeLeadingFlagPairAt24 = includeLeadingFlagPairRawAtA8 != 0,
            layoutModeAt25 = layoutModeRawAtA9,
            auxiliaryByteAt26 = auxiliaryByteRawAtAA,
            framePeriodSecondsAt30 = framePeriodSeconds,
            opaqueDwordAt28 = opaqueDwordAtAC,
            opaqueDwordAt2C = opaqueDwordAtA4,
            contextFlagRawAt34 = contextFlagRawAtCE0,
            contextFlagRawAt35 = contextFlagRawAtCE1
        )
    }

    private fun requireByte(value: Int, source: String) {
        require(value in 0..0xff) { "$source must fit in one byte." }
    }
}
